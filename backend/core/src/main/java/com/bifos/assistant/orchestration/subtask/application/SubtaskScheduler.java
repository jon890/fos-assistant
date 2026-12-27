package com.bifos.assistant.orchestration.subtask.application;

import com.bifos.assistant.chat.conversation.application.dto.AcceptedAccount;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.delegation.application.DelegationRuns;
import com.bifos.assistant.orchestration.subtask.application.dto.SentPayment;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.application.dto.BrowserTurnGranted;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.nextturn.application.dto.DelegationFinished;
import com.bifos.assistant.chat.nextturn.application.dto.SubtaskDelegationSettled;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.dto.TurnClosed;
import com.bifos.assistant.orchestration.subtask.application.dto.NewSubtask;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.SubtaskOrder;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import jakarta.annotation.PostConstruct;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.concurrent.ConcurrentHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import com.bifos.assistant.orchestration.subtask.application.dto.StoppedSubtasks;
import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskStopResult;
import java.util.LinkedHashSet;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 사용자마다 하위 작업 4자리 안에서 차례 대기 줄을 시작한다(docs/features/agent/multi-task-card/design.md 의 「차례 정하기」). 고르기는 사용자
 * 잠금 안에서, 실행은 잠금 밖 가상 스레드에서 한다. 바빠서 되돌린 줄은 바로 다시 시작하지 않고 다음 실행 끝이나 1분 훑기가 시작한다(설계 DECISION15).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SubtaskScheduler {

    private static final List<SubtaskStatus> TERMINAL = Arrays.stream(SubtaskStatus.values()).filter(SubtaskStatus::terminal).toList();

    private final DelegatedSubtaskRepository subtasks;
    private final Subtasks store;
    private final SubtaskCreation creation;
    private final SubtaskAttempts attempts;
    private final SubtaskWaits waits;
    private final DelegatedAskOpening askOpening;
    private final UserExecutionLimiter limiter;
    private final AgentDelegationService delegations;
    private final DelegationRuns runs;
    private final SubtaskRunner runner;
    private final ConversationRepository conversations;
    private final AgentExecutionRepository executions;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final TurnCancellation turns;
    private final LiveProperties<DelegationProperties> properties;
    private final BackgroundTasks backgroundTasks;
    private final BrowserTurns browserTurns;
    private final Clock clock;
    private final DeferredAskNotices deferredAskNotices;
    private final ApplicationEventPublisher events;
    private final AtomicBoolean sweeping = new AtomicBoolean();
    /**
     * 사람의 고침으로 다시 줄 섰지만 옛 넘기기와 승인을 아직 정리하지 않아 시작하지 않을 줄과 붙잡은 요청 수다. 고침이 겹치면 마지막 요청이 풀 때까지
     * 붙잡는다. 서버 한 대 전제다.
     */
    private final Map<Long, Integer> held = new ConcurrentHashMap<>();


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
        return create(userId, conversationId, originExecutionId, questionMessageId, createKey, steps, null);
    }


    /**
     * 사람이 시킨 일을 받을 때 정한 계정을 적어 저장하고 차례를 정한다.
     *
     * @param accepted 그 계정. 비서가 답 안에서 맡긴 일은 null 이다
     */
    public Long create(
        Long userId, Long conversationId, Long originExecutionId, Long questionMessageId, String createKey,
        List<NewSubtask> steps, AcceptedAccount accepted) {
        Long workId = creation.save(userId, conversationId, originExecutionId, questionMessageId, createKey, steps, null, accepted);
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
                runs.release();
                attempts.unstart(userId, subtaskId);
            });
            return;
        }
        picked.forEach(subtaskId -> launch(userId, subtaskId));
    }


    /**
     * 멈춘 하위 작업의 기다림이 끝났을 때 다시 실행을 청한다(설계 「멈춤과 조용한 이어 가기」). 넘기기 닫기, 다시 로그인, 승인 끝을 아는 {@code connector} 가
     * 부른다. {@code PAUSED} 인 줄만 다루고, 실행 중에 온 요청은 버린다. 그 실행의 끝은 실행 끝의 전이가 판정한다. 예외는 로그만 남긴다.
     */
    public void requestResume(Long userId, Long subtaskId) {
        try {
            if (attempts.resumeIfReady(userId, subtaskId)) {
                schedule(userId);
            }
        } catch (RuntimeException ex) {
            log.warn("멈춘 하위 작업을 다시 줄 세우지 못했다 subtaskId={}", subtaskId, ex);
        }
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
            if (execution.subtaskId() != null) {
                boolean busy = attempts.settleRunning(execution.userId(), execution.subtaskId(), null);
                events.publishEvent(new SubtaskDelegationSettled(event.conversationId(), execution.id()));
                if (busy) {
                    // Hermes 가 바빠 되돌린 줄은 다음 실행 끝이나 훑기가 시작한다.
                    return;
                }
                // 끝났거나 사람 손을 기다리는 하위 작업은 브라우저 차례를 놓는다. 로그인을 기다리면 쥔다(설계 「브라우저 차례(PR3)」)
                browserTurns.refresh(execution.userId());
            }
            if (execution.subtaskId() != null
                && subtasks.findById(execution.subtaskId()).filter(row -> row.status() == SubtaskStatus.STOPPED).isPresent()) {
                // 실행 취소로 그만둠이 된 줄(맡긴 답 중지, agent_stop)의 남은 승인과 넘기기를 정리한다. 승인 끝내기는 트랜잭션 밖이어야 해 새 스레드에서 한다
                backgroundTasks.start("subtask-close-" + execution.subtaskId(),
                    () -> closeWaits(execution.userId(), List.of(execution.subtaskId())));
            }
            if (subtasks.existsByUserIdAndStatus(execution.userId(), SubtaskStatus.WAITING)) {
                schedule(execution.userId());
            }
        } catch (RuntimeException ex) {
            log.warn("끝난 실행의 하위 작업을 옮기지 못했다 executionId={}", event.executionId(), ex);
        }
    }


    /**
     * 브라우저 차례가 브라우저 대기 하위 작업에 왔으면 앞에 다시 줄 세우고 차례를 정한다. 로그인 탭이 아직 브라우저를 잠갔으면 풀린 뒤 다시 오는 사건을 기다린다.
     * 차례를 넘긴 쪽의 잠금과 트랜잭션 밖에서 하도록 새 스레드에서 한다.
     */
    @EventListener
    public void onBrowserTurnGranted(BrowserTurnGranted granted) {
        BrowserTurnKeys.subtaskId(granted.holderKey()).ifPresent(subtaskId -> {
            try {
                backgroundTasks.start("subtask-browser-" + subtaskId, () -> resumeBrowserWait(granted.userId(), subtaskId));
            } catch (RuntimeException | Error ex) {
                log.warn("브라우저 차례가 온 하위 작업을 이어 가는 스레드를 띄우지 못했다 subtaskId={}", subtaskId, ex);
            }
        });
    }


    private void resumeBrowserWait(Long userId, Long subtaskId) {
        try {
            if (browserTurns.usable(userId, BrowserTurnKeys.subtask(subtaskId)) && attempts.resumeBrowserWait(userId, subtaskId)) {
                schedule(userId);
            }
        } catch (RuntimeException ex) {
            log.warn("브라우저 차례가 온 하위 작업을 다시 줄 세우지 못했다 subtaskId={}", subtaskId, ex);
        }
    }


    /** turn 이 닫혀 사용자 자리가 비면 차례를 정한다. 중지로 닫혔으면 그 답이 만든 일을 그만둔다(설계 「그만두기」 의 맡긴 답의 중지). */
    void onTurnClosed(TurnClosed closed) {
        if (closed.stopped()) {
            try {
                // 실행 멈춤이 끝나기를 기다리므로 turn 을 닫는 스레드를 붙잡지 않는다
                backgroundTasks.start("subtask-answer-stop-" + closed.conversationId(),
                    () -> stopWorksOfStoppedAnswers(closed.conversationId()));
            } catch (RuntimeException | Error ex) {
                log.warn("멈춘 맡긴 답의 일을 그만두는 스레드를 띄우지 못했다 conversationId={}", closed.conversationId(), ex);
            }
        }
        try {
            Optional<Long> owner = conversations.findById(closed.conversationId()).map(Conversation::userId);
            // 닫힌 turn 이 쥔 브라우저 차례를 놓는다. 그 turn 의 로그인 넘기기가 열려 있으면 쥔다
            owner.ifPresent(browserTurns::refresh);
            owner.filter(userId -> subtasks.existsByUserIdAndStatus(userId, SubtaskStatus.WAITING)).ifPresent(this::schedule);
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
            .collect(Collectors.toMap(DelegatedSubtask::id, DelegatedSubtask::statusForDependents));
        // 사람이 멈춘 맡긴 답이 만든 일은 시작하지 않는다. 그 일은 맡긴 답의 중지 처리가 그만둔다(설계 「그만두기」)
        Set<Long> stoppedOrigins = executions
            .findAllById(waiting.stream().map(DelegatedSubtask::originExecutionId).filter(Objects::nonNull).distinct().toList())
            .stream()
            .filter(origin -> origin.status() == ExecutionStatus.CANCELLED)
            .map(AgentExecution::id)
            .collect(Collectors.toSet());
        int maxActive = properties.current().maxActive();
        long used = store.used(userId);
        for (DelegatedSubtask row : waiting) {
            if (used >= store.max()) {
                break;
            }
            if (!row.dependsOn().stream().allMatch(id -> previous.get(id) == SubtaskStatus.SUCCEEDED)
                || stoppedOrigins.contains(row.originExecutionId())) {
                continue;
            }
            // 사람의 고침으로 다시 줄 선 줄은 옛 정리가 끝나고 옛 실행이 멈출 때까지 시작하지 않는다. 같은 session 에 두 실행이 함께 돌지 않게 한다
            if (held.containsKey(row.id()) || subtaskExecutions.countRunning(row.id()) > 0) {
                continue;
            }
            if (!attempts.start(row.id())) {
                continue;
            }
            if (!runs.tryAcquire(maxActive)) {
                attempts.unstart(userId, row.id());
                break;
            }
            picked.add(row.id());
            used++;
        }
        return null;
    }


    private void launch(Long userId, Long subtaskId) {
        try {
            backgroundTasks.start("subtask-" + subtaskId, () -> runner.runSubtask(userId, subtaskId));
        } catch (RuntimeException | Error ex) {
            runs.release();
            attempts.unstart(userId, subtaskId);
            log.warn("하위 작업 실행 스레드를 띄우지 못했다 subtaskId={}", subtaskId, ex);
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
                store.expirePlans(userId);
                for (DelegatedSubtask subtask : subtasks.findByUserIdAndStatus(userId, SubtaskStatus.RUNNING)) {
                    attempts.settleRunning(userId, subtask.id(), staleBefore);
                }
                // 기다림이 끝난 사건을 놓친 멈춘 줄을 다시 줄 세운다.
                for (DelegatedSubtask subtask : subtasks.findByUserIdAndStatus(userId, SubtaskStatus.PAUSED)) {
                    attempts.resumeIfReady(userId, subtask.id());
                }
                requeueBrowserWaits(userId);
                List<DelegatedSubtask> open = subtasks.findByUserIdAndWorkFinishedAtIsNull(userId);
                open.stream().map(DelegatedSubtask::conversationId).distinct().forEach(this::stopWorksOfStoppedAnswers);
                open.stream()
                    .map(DelegatedSubtask::workId)
                    .distinct()
                    .forEach(workId -> store.settleWork(userId, workId));
                schedule(userId);
                deferredAskNotices.send(userId, clock.instant());
            } catch (RuntimeException ex) {
                log.warn("하위 작업을 훑지 못했다 userId={}", userId, ex);
            }
        }
    }


    /**
     * 브라우저 대기 줄이 차례 줄에 없으면(서버가 다시 떴다) 멈춘 순서로 다시 세우고, 받은 차례의 사건을 놓쳤으면 다시 줄 세운다(설계 「브라우저 차례(PR3)」).
     * 브라우저 대기가 된 때부터 기다림 상한이 지났으면 줄에서 빼고 다시 세우지 않는다(browser-lock 스펙 REQ10).
     */
    private void requeueBrowserWaits(Long userId) {
        List<DelegatedSubtask> waiting = subtasks.findByUserIdAndStatus(userId, SubtaskStatus.BROWSER_WAIT).stream()
            .sorted(SubtaskOrder.of(DelegatedSubtask::pausedAt, DelegatedSubtask::queuedAt, DelegatedSubtask::id))
            .toList();
        for (DelegatedSubtask subtask : waiting) {
            String key = BrowserTurnKeys.subtask(subtask.id());
            browserTurns.keepBlocked(userId, key, subtask.pausedAt());
            if (browserTurns.usable(userId, key)) {
                attempts.resumeBrowserWait(userId, subtask.id());
            }
        }
    }


    /**
     * 그 하위 작업과 그 뒤에 이어지는 끝나지 않은 하위 작업을 그만둔다. 같은 일의 다른 줄은 계속 돈다.
     *
     * @throws ApiException 요청자의 그 대화의 일과 줄이 아니면 {@code CONVERSATION_NOT_FOUND}. 없는 번호와 같은 답이다(rule-47)
     */
    public SubtaskStopResult stopSubtask(Long userId, Long conversationId, Long workId, Long subtaskId) {
        List<DelegatedSubtask> rows = owned(userId, conversationId, workId);
        if (rows.stream().noneMatch(row -> row.id().equals(subtaskId))) {
            throw notFound();
        }
        return stop(userId, workId, SubtaskOrder.withDependents(rows, subtaskId), false, false);
    }


    /** 사용자 잠금을 잡은 호출자가 카드 닫기와 함께 그 줄과 의존 줄을 그만둔다. 커밋 뒤 cleanUpStopped 로 정리한다. */
    public StoppedSubtasks stopSubtaskLocked(Long userId, Long subtaskId, Instant now) {
        DelegatedSubtask row = subtasks.findById(subtaskId).filter(found -> Objects.equals(found.userId(), userId)).orElse(null);
        if (row == null) {
            return new StoppedSubtasks(List.of(), List.of(), false);
        }
        List<DelegatedSubtask> rows = owned(userId, row.conversationId(), row.workId());
        return store.stopLocked(userId, row.workId(), SubtaskOrder.withDependents(rows, subtaskId), false, false, now);
    }


    /** 그 대화에서 카드 없이 브라우저만 기다리며 멈춘 하위 작업이다. */
    public List<DelegatedSubtask> browserWaitsOf(Long conversationId) {
        return subtasks.findByConversationIdAndStatus(conversationId, SubtaskStatus.BROWSER_WAIT);
    }


    /** 지웠는데 브라우저를 기다리는 하위 작업이 남은 대화의 번호다. */
    public List<Long> deletedConversationsWaitingBrowser() {
        return subtasks.findDeletedConversationsWith(SubtaskStatus.BROWSER_WAIT);
    }


    /** 넘기기 「그만할래요」 의 줄 그만두기다. 로그인은 {@code continueDependents} 로 그 줄만 그만둬 뒤 줄이 결과 없이 이어 간다. 없으면 이미 끝난 것과 같다. */
    public SubtaskStopResult stopSubtask(Long userId, Long subtaskId, boolean continueDependents) {
        return subtasks.findById(subtaskId)
            .filter(row -> Objects.equals(row.userId(), userId))
            .map(row -> continueDependents ? stop(userId, row.workId(), Set.of(subtaskId), false, true)
                : stopSubtask(userId, row.conversationId(), row.workId(), subtaskId))
            .orElse(SubtaskStopResult.ALREADY_ENDED);
    }


    /**
     * {@code agent_stop} 의 {@code subtask_id} 다. 요청자의 그 대화의 하위 작업이 아니면 비어 있다. 없는 번호와 같은 답이다(rule-47). 결제를 보냈고 결과가 정해지지
     * 않았으면 {@code PAYMENT_SENT}, 그 결제를 할 일로 옮겼으면 {@code PAYMENT_DEFERRED} 이고 아무것도 바꾸지 않는다.
     */
    public Optional<SubtaskStopResult> stopInConversation(Long userId, Long conversationId, Long subtaskId) {
        return subtasks.findById(subtaskId)
            .filter(row -> Objects.equals(row.userId(), userId) && Objects.equals(row.conversationId(), conversationId))
            .map(this::stopByAssistant);
    }


    /**
     * {@code agent_stop} 의 {@code execution_id} 가 하위 작업의 지금 실행이면 {@link #stopInConversation} 처럼 그 하위 작업을 멈춘다. 실행만 멈추면 이미 돌던 결제 누르기가
     * 그 사이 결제를 보낼 수 있다. 하위 작업이 다시 맡긴 실행처럼 지금 실행이 아니면 비어 있다. 그 실행은 결제를 보내지 못한다.
     */
    public Optional<SubtaskStopResult> stopCurrentExecution(Long userId, Long subtaskId, Long executionId) {
        return subtasks.findById(subtaskId)
            .filter(row -> Objects.equals(row.userId(), userId) && Objects.equals(row.currentExecutionId(), executionId))
            .map(this::stopByAssistant);
    }


    /**
     * {@code agent_stop} 의 {@code execution_id} 가 이미 끝난 실행일 때 본다. 하위 작업이 직접 돈 실행이고 그 하위 작업이 보낸 결제의 결과가 정해지지 않았으면
     * {@link #stopInConversation} 과 같은 답이다. 하위 작업이 다시 맡긴 실행은 결제를 보내지 못해 비어 있다.
     */
    public Optional<SubtaskStopResult> keptByEnded(Long userId, Long subtaskId, Long executionId) {
        boolean nested = executions.findById(executionId).map(AgentExecution::parentExecutionId).flatMap(executions::findById)
            .filter(parent -> subtaskId.equals(parent.subtaskId())).isPresent();
        return nested ? Optional.empty() : kept(store.sentPayment(userId, subtaskId));
    }


    private SubtaskStopResult stopByAssistant(DelegatedSubtask row) {
        return stopByAssistant(row.userId(), row.workId(), SubtaskOrder.withDependents(owned(row.userId(), row.conversationId(), row.workId()), row.id()), false);
    }


    /**
     * 일 전체를 그만둔다. 일에 그만둔 시각을 적어 결과 답이 열리지 않는다.
     *
     * @throws ApiException 요청자의 그 대화의 일이 아니면 {@code CONVERSATION_NOT_FOUND}
     */
    public SubtaskStopResult stopWork(Long userId, Long conversationId, Long workId) {
        List<DelegatedSubtask> rows = owned(userId, conversationId, workId);
        return stop(userId, workId, rows.stream().map(DelegatedSubtask::id).collect(Collectors.toCollection(LinkedHashSet::new)), true, false);
    }


    /** 비서가 일 전체를 그만둔다. 결제를 보냈고 결과가 정해지지 않은 줄이 있으면 {@link #stopInConversation} 처럼 아무것도 바꾸지 않는다. 그 밖은 {@link #stopWork} 와 같다. */
    public SubtaskStopResult stopWorkByAssistant(Long userId, Long conversationId, Long workId) {
        List<DelegatedSubtask> rows = owned(userId, conversationId, workId);
        List<Long> targets = rows.stream().map(DelegatedSubtask::id).toList();
        return stopByAssistant(userId, workId, targets, true);
    }


    /**
     * 사람이 맡긴 답을 멈췄으면 그 답이 만든 일을 일 그만두기처럼 그만둔다. 중지로 닫힌 turn 뒤와 1분 훑기가 부른다. 그 대화에서 마무리하지 않은 일 가운데 맡긴 답
     * 실행이 {@code CANCELLED} 인 일이다.
     */
    void stopWorksOfStoppedAnswers(Long conversationId) {
        Map<Long, List<DelegatedSubtask>> works = subtasks.findByConversationIdAndWorkFinishedAtIsNullAndWorkStoppedAtIsNull(conversationId)
            .stream()
            .collect(Collectors.groupingBy(DelegatedSubtask::workId));
        works.forEach((workId, rows) -> {
            DelegatedSubtask first = rows.getFirst();
            boolean answerStopped = first.originExecutionId() != null && executions.findById(first.originExecutionId())
                .filter(origin -> origin.status() == ExecutionStatus.CANCELLED)
                .isPresent();
            if (answerStopped) {
                log.info("멈춘 맡긴 답이 만든 일을 그만둔다 workId={}", workId);
                stopWork(first.userId(), conversationId, workId);
            }
        });
    }


    private SubtaskStopResult stop(Long userId, Long workId, Set<Long> targets, boolean whole, boolean continueDependents) {
        List<DelegatedSubtask> rows = closeStopped(userId, targets);
        List<Long> open = rows.stream().filter(row -> !row.status().terminal()).map(DelegatedSubtask::id).toList();
        return open.isEmpty() ? SubtaskStopResult.ALREADY_ENDED : settleStop(userId, store.stop(userId, workId, open, whole, continueDependents));
    }


    private SubtaskStopResult stopByAssistant(Long userId, Long workId, Collection<Long> targets, boolean whole) {
        closeStopped(userId, targets);
        StoppedSubtasks stopped = store.stopByAssistant(userId, workId, targets, whole);
        return kept(stopped.sentPayment()).orElseGet(() -> settleStop(userId, stopped));
    }


    private static Optional<SubtaskStopResult> kept(SentPayment sent) {
        return switch (sent) {
            case NONE -> Optional.empty();
            case DEFERRED -> Optional.of(SubtaskStopResult.PAYMENT_DEFERRED);
            case CHECKING -> Optional.of(SubtaskStopResult.PAYMENT_SENT);
        };
    }


    /** 실행 취소로 먼저 그만둠이 된 줄도 남은 승인을 정리한다. 정리는 여러 번 해도 같다. */
    private List<DelegatedSubtask> closeStopped(Long userId, Collection<Long> targets) {
        List<DelegatedSubtask> rows = subtasks.findAllById(targets);
        closeWaits(userId, rows.stream().filter(row -> row.status() == SubtaskStatus.STOPPED).map(DelegatedSubtask::id).toList());
        return rows;
    }


    private SubtaskStopResult settleStop(Long userId, StoppedSubtasks stopped) {
        if (stopped.approvedRunning()) {
            return SubtaskStopResult.APPROVED_RUNNING;
        }
        if (stopped.subtaskIds().isEmpty()) {
            return SubtaskStopResult.ALREADY_ENDED;
        }
        cleanUpStopped(userId, stopped);
        return SubtaskStopResult.STOPPED;
    }


    /** 그 줄들의 시작을 붙잡는다. 고친 줄의 옛 넘기기와 승인을 정리하기 전에 부른다. */
    public void holdStart(Collection<Long> subtaskIds) {
        subtaskIds.forEach(id -> held.merge(id, 1, Integer::sum));
    }


    /** 붙잡은 시작을 놓는다. 부르는 쪽이 이어서 차례를 정한다. */
    public void releaseStart(Collection<Long> subtaskIds) {
        subtaskIds.forEach(id -> held.computeIfPresent(id, (key, count) -> count > 1 ? count - 1 : null));
    }


    /** 사용자 잠금 안에서 그만둔 줄의 넘기기와 승인을 정리하고 도는 실행을 멈춘다. 잠금 밖에서 부른다. {@code replaces} 도 쓴다. */
    public void cleanUpStopped(Long userId, StoppedSubtasks stopped) {
        closeWaits(userId, stopped.subtaskIds());
        if (!stopped.runningExecutionIds().isEmpty()) {
            stopped.runningExecutionIds().forEach(delegations::stopSubtree);
            // 정리와 멈춤 사이에 도는 실행이 새로 낸 승인과 넘기기를 닫는다. 멈춘 실행은 새 줄을 만들지 못한다(DelegatedTaskStop 과 같은 순서)
            closeWaits(userId, stopped.subtaskIds());
        }
        // 그만둔 하위 작업을 브라우저 차례 줄에서 뺀다
        browserTurns.refresh(userId);
    }


    private void closeWaits(Long userId, List<Long> subtaskIds) {
        for (Long subtaskId : subtaskIds) {
            try {
                waits.close(userId, subtaskId);
                askOpening.resolveClosed(userId, subtaskId);
            } catch (RuntimeException ex) {
                log.warn("그만둔 하위 작업의 넘기기와 승인, 질문 알림을 정리하지 못했다 subtaskId={}", subtaskId, ex);
            }
        }
    }


    /** 요청자의 그 대화의 일이다. 아니면 없는 번호와 같은 답이다. */
    private List<DelegatedSubtask> owned(Long userId, Long conversationId, Long workId) {
        List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
        if (rows.isEmpty() || rows.stream().anyMatch(row -> !Objects.equals(row.userId(), userId)
            || !Objects.equals(row.conversationId(), conversationId))) {
            throw notFound();
        }
        return rows;
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist");
    }
}
