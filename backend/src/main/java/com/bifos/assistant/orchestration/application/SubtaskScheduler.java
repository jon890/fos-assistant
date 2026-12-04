package com.bifos.assistant.orchestration.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.nextturn.application.dto.DelegationFinished;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.dto.TurnClosed;
import com.bifos.assistant.orchestration.application.dto.NewSubtask;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.domain.SubtaskOrder;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.infra.SubtaskTexts;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.orchestration.config.DelegationProperties;
import com.bifos.assistant.usage.execution.application.ExecutionOutputs;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import jakarta.annotation.PostConstruct;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 사용자마다 하위 작업 4자리 안에서 차례 대기 줄을 시작한다(docs/features/agent/multi-task-card/design.md 의 「차례 정하기」).
 *
 * <p>차례 고르기와 줄 바꾸기는 사용자 잠금 안에서 하고, 실행은 잠금을 놓은 뒤 가상 스레드에서 시작한다. 부르는 때는 일을 저장한 뒤, 위임
 * 실행이 끝난 뒤, turn 이 닫힌 뒤(사용자 자리가 빈다), 1분 훑기와 기동 직후다.
 *
 * <p>사용자 한도나 Hermes 가 바빠 시작하지 못한 줄은 실패가 아니라 앞에 다시 줄 선다. 되돌린 스레드는 차례 정하기를 다시 부르지 않는다. 다음 실행
 * 끝이나 훑기가 부른다. 바쁜 동안 같은 줄을 쉬지 않고 다시 시작하지 않게 하려는 것이다(설계 DECISION15).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SubtaskScheduler {

    static final String RESULTS_HEADER = "앞 작업이 끝났다. 아래 결과를 받아 위 일을 한다.";

    private static final List<SubtaskStatus> TERMINAL = Arrays.stream(SubtaskStatus.values()).filter(SubtaskStatus::terminal).toList();

    private final DelegatedSubtaskRepository subtasks;
    private final Subtasks store;
    private final SubtaskTexts texts;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final ExecutionOutputs outputs;
    private final UserExecutionLimiter limiter;
    private final AgentDelegationService delegations;
    private final ChildExecutionRunner children;
    private final AgentService agents;
    private final ConversationRepository conversations;
    private final AppUserRepository users;
    private final AgentExecutionRepository executions;
    private final TurnCancellation turns;
    private final LiveProperties<DelegationProperties> properties;
    private final BackgroundTasks backgroundTasks;
    private final Clock clock;
    private final AtomicBoolean sweeping = new AtomicBoolean();


    @PostConstruct
    void listenToTurnClose() {
        turns.addCloseListener(this::onTurnClosed);
    }


    /**
     * 일 하나를 저장하고 차례를 정한다. 요청자가 쓸 수 있는 에이전트인지, 대화가 요청자의 것인지는 부르는 쪽이 확인했다.
     *
     * @return 일 번호. 같은 {@code createKey} 의 요청이 다시 오면 먼저 저장된 일이다
     */
    public Long create(
        Long userId, Long conversationId, Long originExecutionId, Long questionMessageId, String createKey,
        List<NewSubtask> steps) {
        Long workId = store.save(userId, conversationId, originExecutionId, questionMessageId, createKey, steps);
        schedule(userId);
        return workId;
    }


    /** 그 사용자의 차례 대기 줄을 4자리가 찰 때까지 시작한다. */
    public void schedule(Long userId) {
        List<Long> picked = new ArrayList<>();
        try {
            limiter.underUserLock(userId, () -> pick(userId, picked));
        } catch (RuntimeException ex) {
            log.warn("하위 작업 차례를 정하지 못했다 userId={}", userId, ex);
            // 이미 고른 줄은 서버 전체 자리를 얻었지만 돌려줄 실행 스레드가 없다. 자리를 돌려주고 줄을 차례 대기로 되돌린다.
            picked.forEach(subtaskId -> {
                delegations.runs().release();
                store.unstart(userId, subtaskId);
            });
            return;
        }
        picked.forEach(subtaskId -> launch(userId, subtaskId));
    }


    /** 위임 실행이 끝나면 하위 작업의 실행이었을 때 그 하위 작업을 옮기고, 자리가 비었으니 차례를 정한다. 예외는 다른 리스너를 막지 않게 로그만 남긴다. */
    @EventListener
    public void onDelegationFinished(DelegationFinished event) {
        if (event.executionId() == null) {
            return;
        }
        try {
            AgentExecution execution = executions.findById(event.executionId()).orElse(null);
            if (execution == null) {
                return;
            }
            if (execution.subtaskId() != null && store.settleRunning(execution.userId(), execution.subtaskId(), null)) {
                // Hermes 가 바빠 되돌린 줄은 다음 실행 끝이나 훑기가 시작한다. 바로 부르면 바쁜 동안 같은 시작을 되풀이한다.
                return;
            }
            if (subtasks.existsByUserIdAndStatus(execution.userId(), SubtaskStatus.WAITING)) {
                schedule(execution.userId());
            }
        } catch (RuntimeException ex) {
            log.warn("끝난 실행의 하위 작업을 옮기지 못했다 executionId={}", event.executionId(), ex);
        }
    }


    /** turn 이 닫혀 사용자 자리가 비면 차례를 정한다. */
    void onTurnClosed(TurnClosed closed) {
        try {
            conversations.findById(closed.conversationId())
                .map(Conversation::userId)
                .filter(userId -> subtasks.existsByUserIdAndStatus(userId, SubtaskStatus.WAITING))
                .ifPresent(this::schedule);
        } catch (RuntimeException ex) {
            log.warn("turn 이 닫힌 뒤 하위 작업 차례를 정하지 못했다 conversationId={}", closed.conversationId(), ex);
        }
    }


    /** 사용자 잠금 안에서 부른다. 시작할 줄을 {@code RUNNING} 으로 바꾸고 서버 전체 자리를 얻은 번호를 {@code picked} 에 더한다. */
    private Void pick(Long userId, List<Long> picked) {
        List<DelegatedSubtask> waiting = subtasks.findByUserIdAndStatus(userId, SubtaskStatus.WAITING);
        // 앞 줄이 실패하거나 그만둬 시작할 수 없게 된 줄을 놓쳤으면 먼저 정리한다.
        waiting.stream().map(DelegatedSubtask::workId).distinct().forEach(workId -> store.settleWork(userId, workId));
        waiting = subtasks.findByUserIdAndStatus(userId, SubtaskStatus.WAITING).stream()
            .sorted(SubtaskOrder.of(DelegatedSubtask::resumedAt, DelegatedSubtask::queuedAt, DelegatedSubtask::id))
            .toList();
        Map<Long, SubtaskStatus> previous = subtasks
            .findAllById(waiting.stream().flatMap(row -> row.dependsOn().stream()).distinct().toList())
            .stream()
            .collect(Collectors.toMap(DelegatedSubtask::id, DelegatedSubtask::status));
        int maxActive = properties.current().maxActive();
        long used = store.used(userId);
        for (DelegatedSubtask row : waiting) {
            if (used >= store.max()) {
                break;
            }
            if (!row.dependsOn().stream().allMatch(id -> previous.get(id) == SubtaskStatus.SUCCEEDED)) {
                continue;
            }
            if (!store.start(row.id())) {
                continue;
            }
            if (!delegations.runs().tryAcquire(maxActive)) {
                store.unstart(userId, row.id());
                break;
            }
            picked.add(row.id());
            used++;
        }
        return null;
    }


    private void launch(Long userId, Long subtaskId) {
        try {
            backgroundTasks.start("subtask-" + subtaskId, () -> runSubtask(userId, subtaskId));
        } catch (RuntimeException | Error ex) {
            delegations.runs().release();
            store.unstart(userId, subtaskId);
            log.warn("하위 작업 실행 스레드를 띄우지 못했다 subtaskId={}", subtaskId, ex);
        }
    }


    /**
     * 하위 작업 하나를 끝까지 돌린다. 서버 전체 자리는 차례 정하기가 얻었고, 실행을 넘기면 실행 스레드가 돌려준다. 실행 줄이 생기면 그 끝은
     * {@link #onDelegationFinished} 가 옮긴다.
     */
    void runSubtask(Long userId, Long subtaskId) {
        boolean handedOff = false;
        Instant startedAt = null;
        try {
            DelegatedSubtask subtask = subtasks.findById(subtaskId).orElse(null);
            if (subtask == null || subtask.status() != SubtaskStatus.RUNNING) {
                return;
            }
            // 이 시도를 시작한 시각이다. 훑기가 새 시도를 시작했으면 아래 전이가 그 시도를 바꾸지 않는다.
            startedAt = subtask.updatedAt();
            Optional<Conversation> conversation = conversations.findByIdAndUserIdAndDeletedAtIsNull(subtask.conversationId(), userId);
            Optional<AppUser> owner = users.findById(userId);
            if (conversation.isEmpty() || owner.isEmpty()) {
                store.endBeforeRun(userId, subtaskId, SubtaskStatus.STOPPED, startedAt);
                return;
            }
            CurrentUser user = new CurrentUser(
                owner.get().id(), owner.get().email(), owner.get().displayName(), owner.get().groupId(), owner.get().role());
            AgentExecution origin = subtask.originExecutionId() == null
                ? null
                : executions.findById(subtask.originExecutionId()).orElse(null);
            Agent agent = startableAgent(user, subtask.agentId());
            if (origin == null || agent == null) {
                store.endBeforeRun(userId, subtaskId, SubtaskStatus.FAILED, startedAt);
                return;
            }
            // 입력은 데이터베이스를 읽어 실패할 수 있다. 다 만든 뒤에만 서버 전체 자리를 실행 스레드에 넘긴다.
            String input = compose(subtask);
            Handoff handoff = new Handoff();
            handedOff = true;
            delegations.runs().run(
                user, conversation.get(), origin, agent, input, keyOf(subtask), false,
                new RunSession(subtask.runtimeSessionId(), subtask.correlationSessionId()),
                execution -> {
                    if (!store.attach(subtaskId, execution.id(), subtask.updatedAt())) {
                        log.warn("다시 줄 선 하위 작업의 늦은 실행을 멈춘다 subtaskId={} executionId={}", subtaskId, execution.id());
                        delegations.runs().markStopping(execution);
                    }
                },
                handoff);
            if (!handoff.rowCreated()) {
                afterNoRow(userId, subtaskId, startedAt, handoff.failure());
            }
        } catch (RuntimeException ex) {
            log.warn("하위 작업을 시작하지 못했다 subtaskId={}", subtaskId, ex);
            if (!handedOff && startedAt != null) {
                store.endBeforeRun(userId, subtaskId, SubtaskStatus.FAILED, startedAt);
            }
        } finally {
            if (!handedOff) {
                delegations.runs().release();
            }
        }
    }


    /** 실행 줄을 만들기 전에 끝났다. 사용자 한도에 닿았거나 같은 키가 먼저 있으면 다시 줄 서고, 그 밖은 실패다. */
    private void afterNoRow(Long userId, Long subtaskId, Instant startedAt, RuntimeException failure) {
        if (DelegationRuns.isUserBusy(failure) || failure instanceof DataIntegrityViolationException) {
            store.requeue(userId, subtaskId, startedAt);
        } else {
            store.endBeforeRun(userId, subtaskId, SubtaskStatus.FAILED, startedAt);
        }
    }


    /** 맡은 에이전트를 요청자가 지금도 쓸 수 있으면 그 에이전트다. 지워졌거나 꺼졌으면 null 이다. */
    private Agent startableAgent(CurrentUser user, Long agentId) {
        try {
            return agents.findById(agentId).map(agent -> children.startableAgent(user, agent.code())).orElse(null);
        } catch (ApiException ex) {
            log.info("하위 작업의 에이전트를 쓸 수 없다 agentId={} code={}", agentId, ex.code());
            return null;
        }
    }


    /** 주기마다 새 가상 스레드에서 한 번 훑는다. 앞 주기가 아직 돌면 건너뛴다. */
    @Scheduled(
        fixedDelayString = "${assistant.delegation.subtask-sweep-delay:60s}",
        initialDelayString = "${assistant.delegation.subtask-sweep-delay:60s}")
    public void sweep() {
        if (!sweeping.compareAndSet(false, true)) {
            return;
        }
        try {
            backgroundTasks.start("subtask-sweep", () -> {
                try {
                    sweepOnce();
                } finally {
                    sweeping.set(false);
                }
            });
        } catch (RuntimeException | Error ex) {
            sweeping.set(false);
            log.warn("하위 작업 훑기 스레드를 띄우지 못했다", ex);
        }
    }


    /** 기동 정리({@code RestartReconciler})가 남은 실행의 끝을 정한 뒤 끝난 실행의 하위 작업을 옮기고 차례 대기 줄을 다시 시작한다. */
    @EventListener(ApplicationReadyEvent.class)
    @Order(20)
    public void afterStartup() {
        sweep();
    }


    /** 한 번 훑는다. 한 사용자가 실패해도 다른 사용자는 훑는다. 검사가 직접 부른다. */
    public void sweepOnce() {
        Instant staleBefore = clock.instant().minus(properties.current().submitTimeout());
        for (Long userId : subtasks.findUsersWithOpenWork(TERMINAL)) {
            try {
                for (DelegatedSubtask subtask : subtasks.findByUserIdAndStatus(userId, SubtaskStatus.RUNNING)) {
                    store.settleRunning(userId, subtask.id(), staleBefore);
                }
                subtasks.findByUserIdAndWorkFinishedAtIsNull(userId).stream()
                    .map(DelegatedSubtask::workId)
                    .distinct()
                    .forEach(workId -> store.settleWork(userId, workId));
                schedule(userId);
            } catch (RuntimeException ex) {
                log.warn("하위 작업을 훑지 못했다 userId={}", userId, ex);
            }
        }
    }


    /**
     * 맡은 에이전트에게 보낼 글이다(설계 「앞 결과 넘기기」). 지시 뒤에 앞 하위 작업마다 이름과 결과를 붙인다. 결과는 결과 실행의 답이고, 그 실행이
     * 끝난 뒤 끝난 그 하위 작업 안의 위임 답이 있으면 함께 넣는다. 다른 에이전트가 외부 글을 읽어 쓴 것이라 {@link ExternalData} 로 감싸고 하나마다
     * 길이 상한에서 자른다. 저장하지 않고 시작할 때마다 만든다.
     */
    String compose(DelegatedSubtask subtask) {
        String task = texts.task(subtask);
        List<Long> dependsOn = subtask.dependsOn();
        if (dependsOn.isEmpty()) {
            return task;
        }
        int maxChars = properties.current().stepInputMaxChars();
        StringBuilder input = new StringBuilder(task).append("\n\n").append(RESULTS_HEADER);
        subtasks.findAllById(dependsOn).stream()
            .sorted(Comparator.comparingInt(DelegatedSubtask::seq))
            .forEach(previous -> input.append("\n\n## ")
                .append(texts.name(previous))
                .append('\n')
                .append(ExternalData.wrap(clip(resultOf(previous), maxChars))));
        return input.toString();
    }


    /** 결과 실행의 답과, 그 뒤에 끝난 그 하위 작업 안의 위임 답이다. */
    private String resultOf(DelegatedSubtask previous) {
        AgentExecution result = previous.resultExecutionId() == null
            ? null
            : executions.findById(previous.resultExecutionId()).orElse(null);
        if (result == null) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        parts.add(nonNull(outputs.open(result)));
        for (AgentExecution inside : subtaskExecutions.findSucceededInside(previous.id())) {
            if (result.finishedAt() != null && inside.finishedAt() != null && inside.finishedAt().isAfter(result.finishedAt())) {
                parts.add(nonNull(outputs.open(inside)));
            }
        }
        return String.join("\n\n", parts);
    }


    private static String clip(String text, int maxChars) {
        if (text.length() <= maxChars) {
            return text;
        }
        return text.substring(0, maxChars) + "\n(앞 작업 결과가 길어 " + maxChars + "자에서 잘랐다)";
    }


    private static String nonNull(String text) {
        return text == null ? "" : text;
    }


    /**
     * 이번 시도의 위임 키다. {@code DelegationKey} 가 64자리 16진수만 받아 {@code subtask:<번호>:<시작 시각>} 의 SHA-256 을 쓴다. 시작 시각은
     * 줄을 {@code RUNNING} 으로 바꾼 {@code updated_at} 이라 시도마다 다르다.
     */
    static DelegationKey keyOf(DelegatedSubtask subtask) {
        Instant startedAt = subtask.updatedAt();
        long micros = startedAt.getEpochSecond() * 1_000_000L + startedAt.getNano() / 1_000L;
        return new DelegationKey(Sha256.hex("subtask:" + subtask.id() + ":" + micros));
    }
}
