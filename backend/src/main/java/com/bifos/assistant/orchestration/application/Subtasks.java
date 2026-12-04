package com.bifos.assistant.orchestration.application;

import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.chat.purge.application.port.ConversationSubtaskPurge;
import com.bifos.assistant.orchestration.application.dto.NewSubtask;
import com.bifos.assistant.orchestration.application.dto.StoppedSubtasks;
import com.bifos.assistant.orchestration.application.dto.SubtaskWaitState;
import com.bifos.assistant.orchestration.application.port.SubtaskWaits;
import com.bifos.assistant.orchestration.config.DelegationProperties;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.infra.SubtaskTexts;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.application.port.SubtaskSlots;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.usage.execution.application.ExecutionOutputs;
import java.util.Comparator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 하위 작업 줄을 저장하고 상태를 옮긴다(docs/features/agent/multi-task-card/design.md 의 「하위 작업 줄」, 「하위 작업의 상태」).
 *
 * <p>전이는 사용자 잠금({@link UserExecutionLimiter#underUserLock}) 안의 트랜잭션 하나로 하고 잠금을 놓기 전에 커밋한다. 그래야 같은 잠금에서 세는
 * 4자리({@link SubtaskSlots})와 손자의 한도 판정이 바뀐 줄을 본다. 갱신은 지금 상태와 시도를 조건으로 건다(rule-68). 끝 상태로 바꾼 쪽이 뒤 줄 정리와
 * 일의 마무리를 같은 잠금에서 해, 4자리가 차 있어도 일이 끝난다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class Subtasks implements SubtaskSlots, ConversationSubtaskPurge {

    static final String RESULTS_HEADER = "앞 작업이 끝났다. 아래 결과를 받아 위 일을 한다.";
    /** 다시 실행할 때 넘길 끝난 기다림이 없으면 보내는 글이다. 같은 session 이라 맡은 에이전트가 앞 맥락을 안다. */
    static final String RESUME_FALLBACK = "사용자가 기다리던 단계를 마쳤다. 멈춘 단계부터 이어서 한다.";

    private final DelegatedSubtaskRepository subtasks;
    private final SubtaskTexts texts;
    private final ExecutionOutputs outputs;
    private final AgentExecutionRepository executions;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final UserExecutionLimiter limiter;
    private final LiveProperties<DelegationProperties> properties;
    private final TransactionTemplate transactions;
    private final SubtaskWaits waits;
    private final Clock clock;


    /**
     * 일 하나를 저장한다. 차례 정하기는 부르는 쪽({@link SubtaskScheduler#create})이 부른다.
     *
     * @param createKey 만든 요청의 키. 줄마다 뒤에 {@code :<순번>} 을 붙여 적는다
     * @param originExecutionId 일을 맡긴 답의 실행. 하위 작업 실행의 부모다
     * @return 일 번호
     * @throws IllegalArgumentException 줄이 없거나, 자기 순번 이상을 가리키는 {@code after} 가 있다
     */
    Long save(
        Long userId, Long conversationId, Long originExecutionId, Long questionMessageId, String createKey,
        List<NewSubtask> steps) {
        requireOrdered(steps);
        try {
            return transactions.execute(status -> insert(
                userId, conversationId, originExecutionId, questionMessageId, createKey, steps, now()));
        } catch (DataIntegrityViolationException ex) {
            log.info("같은 요청의 일이 먼저 저장됐다 userId={}", userId);
            return subtasks.findByCreateKey(keyOf(createKey, 0)).map(DelegatedSubtask::workId).orElseThrow(() -> ex);
        }
    }


    /** 줄의 이름이다. 암호문이면 풀고 풀지 못하면 대신 보일 글이다. */
    public String name(DelegatedSubtask subtask) {
        return texts.name(subtask);
    }


    @Override
    public boolean full(Long userId) {
        return used(userId) >= max();
    }


    /** 이름과 지시가 사용자의 글이라 대화를 정리할 때 그 대화의 줄을 지운다. 실행 기록은 실행 줄이 따로 남긴다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteSubtasks(Long conversationId) {
        subtasks.deleteByConversation(conversationId);
    }


    /** 그 사용자의 하위 작업이 지금 쓰는 자리 수다. 사용자 잠금 안에서 부른다. */
    long used(Long userId) {
        return subtasks.countRunningSlots(userId);
    }


    int max() {
        return properties.current().maxRunningSubtasks();
    }


    /**
     * 하위 작업의 실행 줄이 생긴 직후 부른다. 그 시도가 아직 {@code RUNNING} 이면 지금 실행과 실행 줄의 하위 작업을 한 트랜잭션에서 적는다.
     *
     * @param startedAt 그 시도를 시작할 때 줄에 적힌 {@code updated_at}
     * @return 적었다. 거짓이면 그 사이 줄이 다시 줄 섰거나(새 시도도 같다) 그만뒀거나 적다 실패한 것이라 부르는 쪽이 방금 만든 실행을 멈춘다.
     * 멈추지 않으면 다시 시작한 시도와 두 번 돈다
     */
    boolean attach(Long userId, Long subtaskId, Long executionId, Instant startedAt) {
        // 훑기의 오래된 줄 되살리기와 같은 사용자 잠금에서 한다. 따로 하면 붙인 직후 훑기가 줄을 되돌려 두 시도가 함께 돈다.
        try {
            return Boolean.TRUE.equals(locked(userId, now -> {
                if (subtasks.attachExecution(subtaskId, executionId, startedAt) == 0) {
                    return false;
                }
                subtaskExecutions.assign(executionId, subtaskId);
                return true;
            }));
        } catch (RuntimeException ex) {
            // 붙이지 못한 실행은 부르는 쪽이 제출 전에 멈춰 CANCELLED 로 닫는다. RUNNING 으로 남아 사용자 자리를 쥐지 않는다.
            log.warn("하위 작업에 실행을 붙이지 못했다 subtaskId={} executionId={}", subtaskId, executionId, ex);
            return false;
        }
    }


    /**
     * 실행이 끝난 하위 작업을 옮긴다. 그 하위 작업에 딸린 실행(안에서 맡긴 실행 포함)이 아직 돌면 바꾸지 않는다. 마지막 실행이 끝날 때 다시 불린다.
     *
     * <p>지금 실행이 이번 시도의 것({@code updated_at} 뒤에 시작함)일 때만 그 끝으로 옮긴다. 이번 시도의 실행이 아직 없고
     * {@code staleBefore} 보다 오래 {@code RUNNING} 이면 시작하다 서버가 내려간 것으로 보고 다시 줄 세운다.
     *
     * @param staleBefore 훑기가 준다. null 이면 오래된 줄을 되돌리지 않는다
     * @return Hermes 가 바빠 다시 줄 세웠다. 부르는 쪽은 이때 차례 정하기를 다시 부르지 않는다(설계 DECISION15)
     */
    boolean settleRunning(Long userId, Long subtaskId, Instant staleBefore) {
        return Boolean.TRUE.equals(locked(userId, now -> {
            DelegatedSubtask subtask = subtasks.findById(subtaskId).orElse(null);
            if (subtask == null || subtask.status() != SubtaskStatus.RUNNING || subtaskExecutions.countRunning(subtaskId) > 0) {
                return false;
            }
            AgentExecution current = subtask.currentExecutionId() == null
                ? null
                : executions.findById(subtask.currentExecutionId()).orElse(null);
            boolean thisAttempt = current != null && !current.startedAt().isBefore(subtask.updatedAt());
            if (!thisAttempt) {
                if (staleBefore != null && subtask.updatedAt().isBefore(staleBefore)) {
                    log.warn("시작하고 실행 줄이 생기지 않은 하위 작업을 다시 줄 세운다 subtaskId={}", subtaskId);
                    subtasks.requeue(subtaskId, subtask.updatedAt(), now);
                }
                return false;
            }
            switch (current.status()) {
                case SUCCEEDED -> {
                    // 사람 손을 기다리면 멈추고, 실행이 끝나기 전에 사람이 끝낸 기다림이 있으면 그 결과로 바로 다시 실행한다(설계 「멈춤과 조용한 이어 가기」).
                    SubtaskWaitState state = waits.of(subtaskId, current.startedAt());
                    if (state.blocked()) {
                        subtasks.pause(subtaskId, subtask.updatedAt(), now);
                        return false;
                    }
                    if (state.resumable()) {
                        subtasks.requeue(subtaskId, subtask.updatedAt(), now);
                        return false;
                    }
                    subtasks.succeed(subtaskId, current.id(), now);
                }
                case FAILED -> {
                    if (ErrorCode.HERMES_BUSY.name().equals(current.errorCode())) {
                        // Hermes 의 동시 실행 상한에 닿은 것은 실패가 아니다. 앞에 다시 줄 선다(설계 DECISION15).
                        return subtasks.requeue(subtaskId, subtask.updatedAt(), now) == 1;
                    } else {
                        subtasks.end(subtaskId, SubtaskStatus.RUNNING, SubtaskStatus.FAILED, subtask.updatedAt(), now);
                    }
                }
                case CANCELLED -> subtasks.end(subtaskId, SubtaskStatus.RUNNING, SubtaskStatus.STOPPED, subtask.updatedAt(), now);
                case RUNNING -> {
                    return false;
                }
            }
            settleWorkLocked(subtask.workId(), now);
            return false;
        }));
    }


    /**
     * 멈춘 하위 작업의 기다림이 모두 끝났으면 앞에 다시 줄 세운다. 실행 중이거나 이미 다시 줄 선 줄은 바꾸지 않는다. 그 실행의 끝은 실행 끝의 전이가 판정한다.
     *
     * @return 다시 줄 세웠다. 부르는 쪽이 차례 정하기를 부른다
     */
    boolean resumeIfReady(Long userId, Long subtaskId) {
        return Boolean.TRUE.equals(locked(userId, now -> {
            DelegatedSubtask subtask = subtasks.findById(subtaskId).orElse(null);
            if (subtask == null || subtask.status() != SubtaskStatus.PAUSED || waits.of(subtaskId, resumeSince(subtaskId)).blocked()) {
                return false;
            }
            return subtasks.resumePaused(subtaskId, now) == 1;
        }));
    }


    /** 다시 실행의 기준 실행(하위 작업 자신의 마지막 성공 실행)이 시작한 시각이다. 없으면 null 이다. */
    Instant resumeSince(Long subtaskId) {
        AgentExecution last = subtaskExecutions.findLastSucceededOwn(subtaskId);
        return last == null ? null : last.startedAt();
    }


    /**
     * 그 일의 줄을 그만둔다. 끝나지 않은 줄만 바꾸고 일의 마무리를 본다. 넘기기와 승인 정리, 실행 멈춤은 부르는 쪽이 잠금 밖에서 한다.
     *
     * @param whole 일 전체를 그만둔다. 일의 모든 줄에 그만둔 시각을 적는다
     * @return 이 호출이 그만둔 줄과, 그 가운데 실행 중이던 줄의 지금 실행 번호
     */
    StoppedSubtasks stop(Long userId, Long workId, Collection<Long> subtaskIds, boolean whole) {
        return locked(userId, now -> {
            if (waits.lockForStop(userId, subtaskIds)) {
                return StoppedSubtasks.APPROVED_RUNNING;
            }
            Map<Long, DelegatedSubtask> before = subtasks.findByWorkIdOrderBySeqAsc(workId).stream()
                .collect(Collectors.toMap(DelegatedSubtask::id, Function.identity()));
            List<Long> stopped = new ArrayList<>();
            List<Long> runningExecutions = new ArrayList<>();
            for (Long id : subtaskIds) {
                DelegatedSubtask row = before.get(id);
                if (row == null || subtasks.stopOpen(id, now) == 0) {
                    continue;
                }
                stopped.add(id);
                if (row.status() == SubtaskStatus.RUNNING && row.currentExecutionId() != null) {
                    runningExecutions.add(row.currentExecutionId());
                }
            }
            if (whole && !stopped.isEmpty()) {
                subtasks.markWorkStopped(workId, now);
            }
            settleWorkLocked(workId, now);
            return new StoppedSubtasks(stopped, runningExecutions, false);
        });
    }


    /** 시작하지 못한 하위 작업을 앞에 다시 줄 세운다. 사용자 한도나 Hermes 가 바빠 실행을 시작하지 못했을 때다. */
    void requeue(Long userId, Long subtaskId, Instant startedAt) {
        locked(userId, now -> subtasks.requeue(subtaskId, startedAt, now));
    }


    /** 서버 전체 자리를 얻지 못했거나 스레드를 띄우지 못해 시작하려던 줄을 되돌린다. */
    void unstart(Long userId, Long subtaskId) {
        locked(userId, now -> subtasks.unstart(subtaskId, now));
    }


    /** 실행 줄을 만들기 전에 끝난 하위 작업을 끝 상태로 바꾸고 일을 정리한다. 대화가 지워졌으면 그만둠, 에이전트를 쓸 수 없으면 실패다. */
    void endBeforeRun(Long userId, Long subtaskId, SubtaskStatus to, Instant startedAt) {
        locked(userId, now -> {
            if (subtasks.end(subtaskId, SubtaskStatus.RUNNING, to, startedAt, now) == 1) {
                subtasks.findById(subtaskId).ifPresent(subtask -> settleWorkLocked(subtask.workId(), now));
            }
            return null;
        });
    }


    /** 그 일의 뒤 줄을 정리하고 모든 줄이 끝났으면 마무리 표시를 한다. 훑기와 차례 정하기가 놓친 전이를 다시 할 때 부른다. */
    void settleWork(Long userId, Long workId) {
        locked(userId, now -> {
            settleWorkLocked(workId, now);
            return null;
        });
    }


    /**
     * 앞 하위 작업이 {@code FAILED} 나 {@code SKIPPED} 인 차례 대기 줄은 {@code SKIPPED}, {@code STOPPED} 인 줄은 {@code STOPPED} 로 바꾼다.
     * 바꾼 줄 뒤의 줄도 같은 규칙을 받도록 더 바꿀 줄이 없을 때까지 되풀이한다. 그 뒤 모든 줄이 끝 상태면 일의 마무리 시각을 적는다.
     *
     * @return 이 호출이 일을 마무리했다
     */
    private boolean settleWorkLocked(Long workId, Instant now) {
        for (boolean changed = true; changed;) {
            changed = false;
            List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
            Map<Long, SubtaskStatus> statuses = rows.stream()
                .collect(Collectors.toMap(DelegatedSubtask::id, DelegatedSubtask::status));
            for (DelegatedSubtask row : rows) {
                SubtaskStatus to = row.status() == SubtaskStatus.WAITING ? afterDependencies(row, statuses) : null;
                if (to != null && subtasks.end(row.id(), SubtaskStatus.WAITING, to, row.updatedAt(), now) == 1) {
                    changed = true;
                }
            }
        }
        List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
        if (rows.isEmpty() || !rows.stream().allMatch(row -> row.status().terminal())) {
            return false;
        }
        return subtasks.markWorkFinished(workId, now) > 0;
    }


    /** 앞 하위 작업 때문에 시작할 수 없게 된 줄의 끝 상태다. 아직 시작할 수 있으면 null 이다. */
    static SubtaskStatus afterDependencies(DelegatedSubtask row, Map<Long, SubtaskStatus> statuses) {
        List<SubtaskStatus> previous = row.dependsOn().stream().map(statuses::get).toList();
        if (previous.contains(SubtaskStatus.FAILED) || previous.contains(SubtaskStatus.SKIPPED)) {
            return SubtaskStatus.SKIPPED;
        }
        return previous.contains(SubtaskStatus.STOPPED) ? SubtaskStatus.STOPPED : null;
    }


    /**
     * 이번 시도의 입력이다. 하위 작업 자신의 성공한 실행이 있으면 멈췄다 이어 가는 것이라 같은 session 에 끝난 기다림의 글만 보낸다(설계 DECISION4).
     * 없으면 처음 시작이라 지시와 앞 결과를 보낸다.
     */
    String inputOf(DelegatedSubtask subtask) {
        Instant since = resumeSince(subtask.id());
        if (since == null) {
            return compose(subtask);
        }
        String input = waits.resumeInput(subtask.id(), since);
        return input.isBlank() ? RESUME_FALLBACK : input;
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


    /** 사용자 잠금 안에서 트랜잭션 하나로 돌리고 잠금을 놓기 전에 커밋한다. */
    private <T> T locked(Long userId, Function<Instant, T> work) {
        return limiter.underUserLock(userId, () -> transactions.execute(status -> work.apply(now())));
    }


    /** 시작하려던 줄을 실행 중으로 바꾼다. 사용자 잠금 안에서 부르고 잠금을 놓기 전에 커밋한다. */
    boolean start(Long subtaskId) {
        Integer started = transactions.execute(status -> subtasks.start(subtaskId, now()));
        return started != null && started == 1;
    }


    private Long insert(
        Long userId, Long conversationId, Long originExecutionId, Long questionMessageId, String createKey,
        List<NewSubtask> steps, Instant now) {
        var existing = subtasks.findByCreateKey(keyOf(createKey, 0));
        if (existing.isPresent()) {
            return existing.get().workId();
        }
        List<DelegatedSubtask> saved = new ArrayList<>();
        for (int seq = 0; seq < steps.size(); seq++) {
            NewSubtask step = steps.get(seq);
            List<Long> dependsOn = step.after().stream().map(index -> saved.get(index).id()).toList();
            Long workId = saved.isEmpty() ? null : saved.getFirst().id();
            DelegatedSubtask row = subtasks.saveAndFlush(DelegatedSubtask.waiting(
                workId, seq, keyOf(createKey, seq), userId, conversationId, originExecutionId, questionMessageId,
                step.agentId(), step.name(), step.task(), dependsOn, RunSession.newSessionId(), now));
            if (workId == null) {
                row.joinWork(row.id());
            }
            texts.seal(row);
            saved.add(row);
        }
        subtasks.flush();
        return saved.getFirst().id();
    }


    private static void requireOrdered(List<NewSubtask> steps) {
        if (steps.isEmpty()) {
            throw new IllegalArgumentException("a work needs at least one subtask");
        }
        for (int seq = 0; seq < steps.size(); seq++) {
            for (int index : steps.get(seq).after()) {
                if (index < 0 || index >= seq) {
                    throw new IllegalArgumentException("after must point to an earlier step: " + index);
                }
            }
        }
    }


    private static String keyOf(String createKey, int seq) {
        return createKey + ":" + seq;
    }


    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
