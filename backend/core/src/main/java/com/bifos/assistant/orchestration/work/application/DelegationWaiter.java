package com.bifos.assistant.orchestration.work.application;

import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.delegation.domain.RunningDelegation;
import static com.bifos.assistant.orchestration.work.application.dto.DelegationWait.NOT_WAITED;

import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.orchestration.work.application.dto.DelegationWait;
import com.bifos.assistant.orchestration.work.application.dto.WorkWait;
import com.bifos.assistant.orchestration.work.application.support.DelegatorWaits;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 대화 turn 의 루트 실행이 {@code agent_delegate} 로 맡긴 일을 그 도구 호출 안에서 기다린다.
 *
 * <p>한 답에서 기다리는 시간은 그 루트가 처음 기다리기 시작한 때부터 흐른 시간으로 세고, 상한은
 * {@link DelegationProperties#delegateWaitMax()} 다. Hermes 는 Control Plane 도구를 하나씩 부르므로 같은 답의 맡김은 차례로 같은
 * 마감까지 기다린다(스펙 assistant-hub DECISION20). 손자 위임과 먼저 살펴보기 트리는 기다리지 않는다(DECISION11).
 *
 * <p>사용자가 루트 turn 을 중지하면(중지 표시가 서면) 곧바로 기다림을 푼다. 그때 끝난 결과를 이 호출이 전했다고 적으면 받을 모델이 이미 멈춰 결과가
 * 어디에도 전해지지 않으므로 {@link DelegationWait#deliverable()} 를 거짓으로 둔다.
 *
 * <p>예산은 프로세스 메모리에 둔다. 루트 잠금과 중지 표시처럼 서버 하나를 전제로 한다. 트랜잭션을 걸지 않는다. 기다리는 동안 DB
 * 연결을 쥐지 않고, 다시 읽은 줄이 같은 영속 컨텍스트의 옛 엔티티가 되지 않게 하기 위해서다.
 *
 * <p>일을 만든 맡김은 일 단위로 기다린다({@link #awaitWork}). 일 전체가 끝나거나 하위 작업 하나라도 사람 손이나 브라우저 차례를 기다리면 멈춘다
 * (docs/features/agent/multi-task-card/design.md 의 「맡기는 도구」).
 */
@Component
@RequiredArgsConstructor
public class DelegationWaiter {

    /** 중지 표시를 다시 보는 간격이다. 중지는 이 시간 안에 기다림을 푼다. */
    static final Duration POLL = Duration.ofSeconds(1);

    private final AgentDelegationService delegations;
    private final TurnCancellation turns;
    private final ProactiveCheckGuard checkGuard;
    private final LiveProperties<DelegationProperties> properties;
    private final AgentExecutionRepository executions;
    private final Clock clock;
    private final DelegatedSubtaskRepository subtasks;
    private final WorkViews views;
    private final WorkFinisher finisher;
    private final WorkResultSource works;
    private final AgentService agents;
    private final DelegatedAsks asks;
    private final DelegatorWaits waits;

    /** 루트 실행 번호마다 첫 기다림을 시작한 시각이다. */
    private final Map<Long, Instant> startedAt = new ConcurrentHashMap<>();


    /**
     * 맡긴 실행이 끝나거나 질문을 올릴 때까지 남은 예산만큼 기다린 뒤 다시 읽는다.
     *
     * @param origin 이 {@code agent_delegate} 호출의 origin 실행
     * @param executionId 방금 맡긴 실행
     */
    public DelegationWait await(AgentExecution origin, Long executionId) {
        if (origin.parentExecutionId() != null || checkGuard.isCheckTree(origin)) {
            return NOT_WAITED;
        }
        Duration max = properties.current().delegateWaitMax();
        if (max.isZero()) {
            return NOT_WAITED;
        }
        if (sameProfile(origin, executionId)) {
            // Hermes 는 profile 마다 Control Plane 도구 호출을 하나씩 보낸다. 맡은 실행이 같은 profile 이면 그 실행의 도구 호출이
            // 이 기다림 뒤에 서서 끝날 수 없다(hermes/plugins/fos-ctx/README.md 「호출은 profile 마다 하나씩 나간다」)
            return NOT_WAITED;
        }
        return waits.during(origin.id(), () -> waitFor(origin, executionId, max));
    }


    private DelegationWait waitFor(AgentExecution origin, Long executionId, Duration max) {
        Long rootId = origin.treeRootId();
        Duration remaining = remaining(rootId, max);
        RunningDelegation delegation = delegations.running(executionId);
        // 예산을 다 쓴 같은 답의 맡김과 이 서버가 돌리지 않는 맡김은 기다리지 않고 지금 상태를 준다
        Instant deadline = clock.instant().plus(remaining);
        AgentExecution execution = executions.findById(executionId).orElse(null);
        while (delegation != null && !remaining.isZero() && !turns.isCancelled(rootId) && !Thread.currentThread().isInterrupted()) {
            if (asks.askingUnder(execution)) {
                return new DelegationWait(execution, false, true, true);
            }
            Duration left = Duration.between(clock.instant(), deadline);
            if (left.isNegative() || left.isZero() || delegation.awaitEnded(left.compareTo(POLL) < 0 ? left : POLL)) {
                break;
            }
            execution = executions.findById(executionId).orElse(null);
        }
        execution = executions.findById(executionId).orElse(null);
        boolean asking = !turns.isCancelled(rootId) && asks.askingUnder(execution);
        boolean ended = execution != null && execution.status() != ExecutionStatus.RUNNING;
        return new DelegationWait(execution, ended && !asking && !turns.isCancelled(rootId), true, asking);
    }


    /**
     * 맡긴 일의 모든 하위 작업이 끝나거나, 하나라도 사람 손이나 브라우저 차례를 기다리거나, 남은 예산을 다 쓸 때까지 기다린다. 예산은 {@link #await} 와
     * 같은 루트의 것을 함께 쓴다. 모두 끝났고 중지되지 않았으면 일의 결과를 받아 가서 결과 답 자동 turn 이 열리지 않게 한다(스펙 DECISION25).
     *
     * <p>기다리는 동안 일은 {@link WorkFinisher} 가 붙잡아 결과 답을 열지 않는다. 받아 가지 못하고 끝나면 놓으면서 결과 답을 판정한다.
     *
     * @param origin 일을 만든 맡긴 답의 실행
     */
    public WorkWait awaitWork(AgentExecution origin, Long workId) {
        Duration max = properties.current().delegateWaitMax();
        List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
        if (max.isZero() || rows.isEmpty() || sameProfile(origin, rows)) {
            // 같은 profile 의 맡은 에이전트는 이 기다림 뒤에 서서 끝날 수 없다(fos-ctx 「호출은 profile 마다 하나씩 나간다」)
            return new WorkWait(views.lines(rows, 0), false, ended(rows), needsPerson(rows), false);
        }
        return waits.during(origin.id(), () -> waitForWork(origin, workId, max, rows));
    }


    private WorkWait waitForWork(AgentExecution origin, Long workId, Duration max, List<DelegatedSubtask> found) {
        List<DelegatedSubtask> rows = found;
        Long rootId = origin.treeRootId();
        Instant deadline = clock.instant().plus(remaining(rootId, max));
        boolean delivered = false;
        finisher.hold(workId);
        try {
            // 맡은 에이전트가 질문을 올리면 그 실행이 끝나 줄이 멈추기를 기다리지 않고 바로 푼다(delegated-ask 스펙 DECISION16)
            while (!ended(rows) && !needsPerson(rows) && !asks.asking(rows) && !turns.isCancelled(rootId) && sleepUntil(deadline)) {
                rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
            }
            boolean finished = ended(rows) && rows.getFirst().workFinishedAt() != null;
            if (finished && !turns.isCancelled(rootId)) {
                // 조건부 update 다. 다른 쪽이 먼저 받아 갔으면 결과는 따로 온다
                delivered = works.receiveInAnswer(workId, origin.id());
            }
            int maxChars = properties.current().stepInputMaxChars();
            return new WorkWait(views.lines(rows, delivered ? maxChars : 0), true, ended(rows), needsPerson(rows), delivered);
        } finally {
            finisher.release(workId, delivered);
        }
    }


    /** 마감 전이면 한 번 쉬고 참이다. 마감이 지났거나 끊겼으면 거짓이다. */
    private boolean sleepUntil(Instant deadline) {
        Duration left = Duration.between(clock.instant(), deadline);
        if (left.isNegative() || left.isZero() || Thread.currentThread().isInterrupted()) {
            return false;
        }
        try {
            Thread.sleep(left.compareTo(POLL) < 0 ? left : POLL);
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }


    private static boolean ended(List<DelegatedSubtask> rows) {
        return !rows.isEmpty() && rows.stream().allMatch(row -> row.status().terminal());
    }


    private static boolean needsPerson(List<DelegatedSubtask> rows) {
        return rows.stream().anyMatch(row -> row.status() == SubtaskStatus.PAUSED || row.status() == SubtaskStatus.BROWSER_WAIT);
    }


    private boolean sameProfile(AgentExecution origin, List<DelegatedSubtask> rows) {
        return origin.profileName() != null && agents.byIds(rows.stream().map(DelegatedSubtask::agentId).distinct().toList())
            .values()
            .stream()
            .anyMatch(agent -> origin.profileName().equals(agent.hermesProfile()));
    }


    private boolean sameProfile(AgentExecution origin, Long executionId) {
        return executions.findById(executionId)
            .map(child -> child.profileName() != null && child.profileName().equals(origin.profileName()))
            .orElse(false);
    }


    /**
     * 그 루트가 한 답 안에서 더 기다릴 수 있는 시간이다. 처음 부르면 지금을 시작으로 적는다.
     *
     * <p>그 루트의 첫 시각은 turn 이 도는 동안 지우지 않는다. 시간으로 지우면 첫 기다림 뒤 오래 돈 같은 답이 새 맡김에서 상한을 다시
     * 받는다. 다른 루트의 항목은 그 turn 이 이 프로세스에서 닫혔으면({@link TurnCancellation#find} 가 비면) 이때 지운다.
     */
    Duration remaining(Long rootId, Duration max) {
        if (max == null || max.isZero() || max.isNegative()) {
            return Duration.ZERO;
        }
        Instant now = clock.instant();
        startedAt.keySet().removeIf(id -> !id.equals(rootId) && turns.find(id).isEmpty());
        Instant started = startedAt.computeIfAbsent(rootId, ignored -> now);
        Duration left = Duration.between(now, started.plus(max));
        return left.isNegative() ? Duration.ZERO : left;
    }
}
