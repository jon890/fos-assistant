package com.bifos.assistant.orchestration.subtask.application;

import com.bifos.assistant.chat.purge.application.port.ConversationSubtaskPurge;
import com.bifos.assistant.orchestration.subtask.application.dto.SentPayment;
import com.bifos.assistant.orchestration.subtask.application.dto.StoppedSubtasks;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkFinished;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.WorkPlan;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.application.port.SubtaskSlots;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 일을 그만두거나 로그인 만료로 끝내고 되살리며, 모든 줄이 끝나면 일을 마무리한다. 하위 작업 줄의 전이가 함께 쓰는 사용자 잠금을 갖는다
 * (docs/features/agent/multi-task-card/design.md 의 「하위 작업 줄」, 「하위 작업의 상태」). 새 줄의 저장은 {@link SubtaskCreation}, 시도의 전이는 {@link SubtaskAttempts} 가 한다.
 *
 * <p>전이는 사용자 잠금({@link UserExecutionLimiter#underUserLock}) 안의 트랜잭션 하나로 하고 잠금을 놓기 전에 커밋한다. 그래야 같은 잠금에서 세는
 * 4자리({@link SubtaskSlots})와 손자의 한도 판정이 바뀐 줄을 본다. 갱신은 지금 상태와 시도를 조건으로 건다(rule-68). 끝 상태로 바꾼 쪽이 뒤 줄 정리와
 * 일의 마무리를 같은 잠금에서 해, 4자리가 차 있어도 일이 끝난다. 마무리한 쪽이 {@link WorkFinished} 를 내고 결과 답은 커밋 뒤에 열린다.
 */
@Service
@RequiredArgsConstructor
public class Subtasks implements SubtaskSlots, ConversationSubtaskPurge {

    private final DelegatedSubtaskRepository subtasks;
    private final SubtaskTexts texts;
    private final AgentExecutionRepository executions;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final UserExecutionLimiter limiter;
    private final LiveProperties<DelegationProperties> properties;
    private final TransactionTemplate transactions;
    private final SubtaskWaits waits;
    private final DelegatedAskResumes resumes;
    private final DelegatedAskOpening askOpening;
    private final ApplicationEventPublisher events;
    private final Clock clock;


    /** 줄의 이름이다. 암호문이면 풀고 풀지 못하면 대신 보일 글이다. */
    public String name(DelegatedSubtask subtask) {
        return texts.name(subtask);
    }


    @Override
    public boolean full(Long userId, Long subtaskId) {
        if (subtaskId != null && subtaskExecutions.countRunning(subtaskId) == 0
            && subtasks.findById(subtaskId).filter(row -> row.status() == SubtaskStatus.RUNNING).isPresent()) {
            return false;
        }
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
     * 그 일의 줄을 그만둔다. 끝나지 않은 줄만 바꾸고 일의 마무리를 본다. 넘기기와 승인 정리, 실행 멈춤은 부르는 쪽이 잠금 밖에서 한다.
     *
     * @param whole 일 전체를 그만둔다. 일의 모든 줄에 그만둔 시각을 적는다
     * @param continueDependents 그만둔 줄 뒤에 이어지는 줄이 그 줄을 끝난 앞 작업으로 보고 시작한다({@link SubtaskStatus#forDependents})
     * @return 이 호출이 그만둔 줄과, 그 가운데 실행 중이던 줄의 지금 실행 번호
     */
    public StoppedSubtasks stop(Long userId, Long workId, Collection<Long> subtaskIds, boolean whole, boolean continueDependents) {
        return locked(userId, now -> stopLocked(userId, workId, subtaskIds, whole, continueDependents, now));
    }


    /** 비서가 멈춘다. {@link #sentPaymentLocked} 가 있으면 아무것도 바꾸지 않고 그 상태를 준다. 끝난 줄도 결제는 확인하는 중일 수 있어 함께 본다. */
    StoppedSubtasks stopByAssistant(Long userId, Long workId, Collection<Long> subtaskIds, boolean whole) {
        return lockedWithPayments(userId, now -> {
            List<DelegatedSubtask> rows = subtasks.findAllById(subtaskIds);
            SentPayment sent = sentPaymentLocked(rows);
            if (sent != SentPayment.NONE) {
                return StoppedSubtasks.keeping(sent);
            }
            List<Long> open = rows.stream().filter(row -> !row.status().terminal()).map(DelegatedSubtask::id).toList();
            return open.isEmpty() ? StoppedSubtasks.NONE : stopLocked(userId, workId, open, whole, false, now);
        });
    }


    /** 그 하위 작업에서 비서가 그대로 둬야 하는 보낸 결제다. 멈출 것이 없는 끝난 실행을 물을 때 쓴다. */
    SentPayment sentPayment(Long userId, Long subtaskId) {
        return lockedWithPayments(userId, now -> sentPaymentLocked(subtasks.findAllById(List.of(subtaskId))));
    }


    /**
     * 이 줄들에서 비서가 멈추거나 고치면 안 되는 보낸 결제다. 멈추기와 고치기가 함께 쓴다. 사용자가 그만둔 줄의 결제는 보지 않는다. {@link #lockedWithPayments}
     * 안에서 부른다.
     */
    public SentPayment sentPaymentLocked(Collection<DelegatedSubtask> rows) {
        return waits.sentPayment(rows.stream().filter(row -> row.status() != SubtaskStatus.STOPPED).map(DelegatedSubtask::id).toList());
    }


    /** 호출자가 locked 로 사용자 잠금과 트랜잭션을 잡은 뒤 카드 전이와 함께 호출한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public StoppedSubtasks stopLocked(Long userId, Long workId, Collection<Long> subtaskIds, boolean whole, boolean continueDependents, Instant now) {
        if (waits.lockForStop(userId, subtaskIds)) {
            return StoppedSubtasks.APPROVED_RUNNING;
        }
        Map<Long, DelegatedSubtask> before = subtasks.findByWorkIdOrderBySeqAsc(workId).stream()
            .collect(Collectors.toMap(DelegatedSubtask::id, Function.identity()));
        if (before.values().stream().anyMatch(row -> row.status() == SubtaskStatus.PLANNED)) {
            // 시작하지 않은 계획은 줄 하나만 그만두지 않고 계획 전체를 접는다(docs/features/agent/plan-preview/design.md 의 「접기」)
            return new StoppedSubtasks(subtasks.foldPlan(workId, now) > 0 ? List.copyOf(before.keySet()) : List.of(), List.of(), false);
        }
        List<Long> stopped = new ArrayList<>();
        List<Long> runningExecutions = new ArrayList<>();
        for (Long id : subtaskIds) {
            DelegatedSubtask row = before.get(id);
            if (row == null || subtasks.stopOpen(id, continueDependents, now) == 0) {
                continue;
            }
            stopped.add(id);
            askOpening.resolveClosed(userId, id);
            if (row.status() == SubtaskStatus.RUNNING && row.currentExecutionId() != null) {
                runningExecutions.add(row.currentExecutionId());
            }
        }
        if (whole && !stopped.isEmpty()) {
            subtasks.markWorkStopped(workId, now);
        }
        settleWorkLocked(workId, now);
        return new StoppedSubtasks(stopped, runningExecutions, false);
    }


    /** 기한이 지난 계획을 고치기와 같은 사용자 잠금 안에서 접는다(docs/features/agent/plan-preview/design.md 의 「기한」). */
    void expirePlans(Long userId) {
        locked(userId, now -> subtasks.expirePlans(userId, now.minus(WorkPlan.TTL), now));
    }


    /** 그 일의 뒤 줄을 정리하고 모든 줄이 끝났으면 마무리 표시를 한다. 훑기와 차례 정하기가 놓친 전이를 다시 할 때 부른다. */
    void settleWork(Long userId, Long workId) {
        locked(userId, now -> {
            settleWorkLocked(workId, now);
            return null;
        });
    }


    /**
     * 로그인만 기다리던 현재 시도를 만료로 끝낸다. 관측한 시도와 달라졌으면 아무 것도 바꾸지 않는다.
     * 만료 결과가 필요한 뒤 줄만 못 함으로 끝내고, 모든 줄이 끝난 경우 결과 답을 만들지 않는 마무리 이유를 남긴다.
     */
    public boolean expireLoginWait(Long userId, Long subtaskId, Long executionId, Instant observedAt) {
        return locked(userId, now -> expireLoginWaitLocked(userId, subtaskId, executionId, observedAt, now));
    }


    /** 호출자가 locked 로 사용자 잠금과 트랜잭션을 잡은 뒤 카드 전이와 함께 호출한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean expireLoginWaitLocked(Long userId, Long subtaskId, Long executionId, Instant observedAt, Instant now) {
        DelegatedSubtask row = subtasks.findById(subtaskId).orElse(null);
        if (row == null || !userId.equals(row.userId()) || !executionId.equals(row.currentExecutionId())
            || !observedAt.equals(row.updatedAt()) || row.status() != SubtaskStatus.PAUSED) {
            return false;
        }
        var run = executions.findById(executionId).filter(e -> userId.equals(e.userId())).orElse(null);
        if (run == null) {
            return false;
        }
        if (resumes.merge(row, run.startedAt(), waits.of(subtaskId, run.startedAt())).blocked()) {
            return true;
        }
        if (subtasks.expireLoginWait(subtaskId, userId, executionId, observedAt, now) == 0) {
            return false;
        }
        askOpening.resolveClosed(userId, subtaskId);
        settleWorkLocked(row.workId(), now, true);
        return true;
    }


    /**
     * 로그인 만료로 끝난 줄과, 그 만료 때문에 못 하게 된 뒤 줄을 다시 기다리게 한다. 다른 까닭으로 끝난 줄은 그대로 둔다. 끝난 일이면 마무리를 지워, 다시 끝날 때 결과 답이
     * 나가게 한다. 호출자가 {@link #locked} 로 사용자 잠금과 트랜잭션을 잡은 뒤 카드 전이와 함께 부르고, 커밋한 뒤 차례 정하기를 부른다.
     *
     * @return 되살린 만료 줄 수. 0이면 그사이 일을 그만뒀거나 다른 길로 다시 진행됐다
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int reopenLoginExpiredLocked(Long userId, Collection<Long> subtaskIds, Instant now) {
        int reopened = 0;
        for (Long id : subtaskIds) {
            if (subtasks.reopenLoginExpired(id, userId, now) == 0) {
                continue;
            }
            reopened++;
            Long workId = subtasks.findById(id).orElseThrow().workId();
            subtasks.restoreSkippedByLoginExpiry(workId, id, now);
            subtasks.clearWorkFinished(workId);
            // 다른 만료된 줄도 기다리던 뒤 줄은 그 줄을 까닭으로 다시 못 함이 된다
            settleWorkLocked(workId, now);
        }
        return reopened;
    }


    /**
     * 앞 하위 작업이 {@code FAILED} 나 {@code SKIPPED} 인 차례 대기 줄은 {@code SKIPPED}, {@code STOPPED} 인 줄은 {@code STOPPED} 로 바꾼다.
     * 로그인 그만두기로 그 줄만 그만둔 앞 줄은 끝난 앞 작업으로 보아 뒤 줄이 시작한다({@link DelegatedSubtask#statusForDependents()}).
     * 바꾼 줄 뒤의 줄도 같은 규칙을 받도록 더 바꿀 줄이 없을 때까지 되풀이한다. 그 뒤 모든 줄이 끝 상태면 일의 마무리 시각을 적는다.
     *
     * @return 이 호출이 일을 마무리했다
     */
    public boolean settleWorkLocked(Long workId, Instant now) {
        return settleWorkLocked(workId, now, false);
    }


    /** 로그인 만료 전이가 이번 호출에서 일을 마지막으로 끝냈을 때만 결과 답 생략 이유를 남긴다. */
    private boolean settleWorkLocked(Long workId, Instant now, boolean loginExpiryTransition) {
        for (boolean changed = true; changed;) {
            changed = false;
            List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
            Map<Long, SubtaskStatus> statuses = rows.stream()
                .collect(Collectors.toMap(DelegatedSubtask::id, DelegatedSubtask::statusForDependents));
            Map<Long, DelegatedSubtask> byId = rows.stream().collect(Collectors.toMap(DelegatedSubtask::id, Function.identity()));
            for (DelegatedSubtask row : rows) {
                SubtaskStatus to = row.status() == SubtaskStatus.WAITING ? afterDependencies(row, statuses) : null;
                Long expiryCause = loginExpiryCause(row, byId);
                int ended = to == SubtaskStatus.SKIPPED && expiryCause != null
                    ? subtasks.skipForLoginExpiry(row.id(), row.updatedAt(), expiryCause, now)
                    : to == null ? 0 : subtasks.end(row.id(), SubtaskStatus.WAITING, to, row.updatedAt(), now);
                if (ended == 1) {
                    changed = true;
                }
            }
        }
        List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
        if (rows.isEmpty() || !rows.stream().allMatch(row -> row.status().terminal())) {
            return false;
        }
        boolean startFailure = rows.getFirst().workStoppedAt() == null && rows.stream()
            .noneMatch(row -> SubtaskStatus.answerable(row.status(), row.currentExecutionId()))
            && rows.stream().anyMatch(row -> row.status() == SubtaskStatus.FAILED);
        int finished = loginExpiryTransition ? subtasks.markWorkFinishedForLoginExpiry(workId, now) : subtasks.markWorkFinished(workId, now, startFailure);
        if (finished == 0) {
            return false;
        }
        DelegatedSubtask first = rows.getFirst();
        events.publishEvent(new WorkFinished(first.userId(), first.conversationId(), workId));
        return true;
    }


    /** 앞 하위 작업 때문에 시작할 수 없게 된 줄의 끝 상태다. 아직 시작할 수 있으면 null 이다. */
    static SubtaskStatus afterDependencies(DelegatedSubtask row, Map<Long, SubtaskStatus> statuses) {
        List<SubtaskStatus> previous = row.dependsOn().stream().map(statuses::get).toList();
        if (previous.contains(SubtaskStatus.FAILED) || previous.contains(SubtaskStatus.SKIPPED)
            || previous.contains(SubtaskStatus.LOGIN_EXPIRED)) {
            return SubtaskStatus.SKIPPED;
        }
        return previous.contains(SubtaskStatus.STOPPED) ? SubtaskStatus.STOPPED : null;
    }


    private static Long loginExpiryCause(DelegatedSubtask row, Map<Long, DelegatedSubtask> rows) {
        return row.dependsOn().stream()
            .map(rows::get)
            .filter(Objects::nonNull)
            .map(previous -> previous.status() == SubtaskStatus.LOGIN_EXPIRED ? previous.id() : previous.loginExpiredSubtaskId())
            .filter(Objects::nonNull)
            .findFirst().orElse(null);
    }


    /** 사용자 잠금 안에서 트랜잭션 하나로 돌리고 잠금을 놓기 전에 커밋한다. 계획 만들기와 고치기(plan-preview)도 쓴다. */
    public <T> T locked(Long userId, Function<Instant, T> work) {
        return limiter.underUserLock(userId, () -> transactions.execute(status -> work.apply(now())));
    }


    /**
     * {@link #locked} 에 더해 사용자 행을 가장 먼저 잠근다. 사용자 잠금은 이 서버의 메모리에만 있고 결제를 보내는 쪽은 사용자 행만 잠근다. 줄이나 결제를 먼저 읽으면
     * 기다린 뒤에도 그사이 커밋된 결제를 보지 못한다(rule-68).
     */
    public <T> T lockedWithPayments(Long userId, Function<Instant, T> work) {
        return locked(userId, now -> {
            waits.lockUser(userId);
            return work.apply(now);
        });
    }


    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
