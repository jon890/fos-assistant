package com.bifos.assistant.orchestration.delegation.application;

import com.bifos.assistant.orchestration.delegation.application.dto.DelegationPromotionInput;
import com.bifos.assistant.orchestration.delegation.domain.RunningDelegation;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 이 서버가 돌리는 위임 실행의 등록과 중지 표시, 서버 전체 실행 자리를 함께 소유한다. 실행을 끝까지 돌리는 일은 {@link DelegationRunner} 가 한다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class DelegationRuns {

    private final TurnCancellation turns;
    private final AgentRuntimes runtimes;
    private final AgentService agents;

    /** 도는 실행의 중지 표시와 run 참조다. 서버가 다시 뜬 뒤 남은 실행은 기동 정리가 맡는다. */
    private final ConcurrentHashMap<Long, RunningDelegation> running = new ConcurrentHashMap<>();

    /** 실행을 끝까지 돈 가상 스레드가 돌려주는 서버 전체 위임 자리다. */
    private final DelegationSlots activeDelegations = new DelegationSlots();


    public boolean tryAcquire(int maxActive) {
        return activeDelegations.tryAcquire(maxActive);
    }


    public void release() {
        activeDelegations.release();
    }


    RunningDelegation find(Long executionId) {
        return running.get(executionId);
    }


    /** 실행 줄이 생긴 실행을 등록한다. 등록한 뒤부터 중지 표시를 켤 수 있다. */
    void register(Long executionId, RunningDelegation delegation) {
        running.put(executionId, delegation);
    }


    /** 끝난 실행의 등록을 뗀다. 같은 번호에 다른 실행이 등록돼 있으면 두어 둔다. */
    void unregister(Long executionId, RunningDelegation delegation) {
        running.remove(executionId, delegation);
    }


    /** 중지를 보낸다. 보내지 못해도 중지 표시는 켜진 채라, 실행이 끝날 때 CANCELLED 로 적힌다. */
    void sendStop(RunningDelegation delegation, String runId) {
        try {
            runtimes.of(delegation.target()).stop(delegation.target(), runId);
        } catch (RuntimeException ex) {
            log.warn("위임 실행의 Hermes run 을 멈추지 못했다 executionId={} runId={}", delegation.executionId(), runId, ex);
        }
    }


    /**
     * 잠금 안에서 중지 표시를 켠다. 돌려준 명령은 잠금 밖에서 Hermes 에 중지를 보낸다.
     */
    Runnable prepareStop(AgentExecution execution) {
        RunningDelegation delegation = find(execution.id());
        if (delegation == null) {
            return () -> {
                if (execution.hermesRunId() != null) {
                    stopDetached(execution);
                }
            };
        }
        String runId = delegation.requestStop();
        return () -> {
            if (runId != null) {
                sendStop(delegation, runId);
            }
        };
    }


    /** 실행이 끝나도 서로 다른 순간의 지시와 안내가 섞이지 않게 한 실행에서 함께 얻는다. */
    public DelegationPromotionInput promotionInputOf(Long executionId) {
        RunningDelegation delegation = find(executionId);
        return delegation == null ? new DelegationPromotionInput("", null, null)
            : new DelegationPromotionInput(delegation.task(), delegation.pickedTier(), delegation.guidance());
    }


    /** 올라온 일의 실행은 원래 turn 중지에서 뗀다. */
    public void detachFromTurn(AgentExecution top, List<AgentExecution> tree) {
        for (Long id : idsUnder(top.id(), tree)) {
            RunningDelegation delegation = find(id);
            if (delegation != null) {
                delegation.detachFromTurn();
                String runId = delegation.runId();
                if (runId != null) {
                    turns.untrackRun(top.treeRootId(), runId);
                }
            }
        }
    }


    /** 이 서버가 돌리는 실행이면 중지 표시만 켠다. Hermes 에 보내지 않는다. 루트 잠금 안에서 부른다. */
    public void markStopping(AgentExecution execution) {
        RunningDelegation delegation = find(execution.id());
        if (delegation != null) {
            delegation.requestStop();
        }
    }


    /** 그 실행이 이 서버에서 돌고 중지 표시가 켜졌는가. 그만두는 중인 실행이 새로 맡기지 못하게 한다. */
    public boolean stopping(AgentExecution execution) {
        RunningDelegation delegation = find(execution.id());
        return delegation != null && delegation.stopRequested();
    }


    /**
     * 실행 하나와 그 아래(부모 사슬로 내려간 것)에서 도는 실행이다. 한 바퀴에 더한 것이 없으면 멈추므로 사슬이 순환해도 끝난다.
     *
     * @param tree 같은 루트의 실행들. {@code top} 이 들어 있지 않아도 된다
     */
    static List<AgentExecution> runningUnder(AgentExecution top, List<AgentExecution> tree) {
        Set<Long> inside = idsUnder(top.id(), tree);
        Set<Long> seen = new HashSet<>();
        return Stream.concat(Stream.of(top), tree.stream())
            .filter(execution -> inside.contains(execution.id()) && execution.status() == ExecutionStatus.RUNNING)
            .filter(execution -> seen.add(execution.id()))
            .toList();
    }


    /** 실행 자신과 부모 사슬로 이어지는 자손의 번호다. 형제 실행은 포함하지 않는다. */
    public static Set<Long> idsUnder(Long executionId, List<AgentExecution> tree) {
        Set<Long> inside = new HashSet<>(Set.of(executionId));
        for (boolean grew = true; grew;) {
            grew = false;
            for (AgentExecution execution : tree) {
                if (execution.parentExecutionId() != null && inside.contains(execution.parentExecutionId())) {
                    grew |= inside.add(execution.id());
                }
            }
        }
        return inside;
    }


    /**
     * 끊긴 실행의 run 에 중지를 보낸다. 에이전트 행이 없거나 보내지 못하면 거짓이다.
     */
    boolean stopDetached(AgentExecution execution) {
        Optional<Agent> found = agents.findById(execution.agentId());
        if (found.isEmpty()) {
            log.warn(
                "에이전트 행이 없어 끊긴 위임 실행의 Hermes run 을 멈추지 못했다 executionId={} agentId={}",
                execution.id(),
                execution.agentId());
            return false;
        }
        try {
            RuntimeTarget target = found.get().runtimeTargetOf(execution.runtime(), execution.profileName());
            runtimes.of(target).stop(target, execution.hermesRunId());
            return true;
        } catch (RuntimeException ex) {
            log.warn("끊긴 위임 실행의 Hermes run 을 멈추지 못했다 executionId={}", execution.id(), ex);
            return false;
        }
    }


    public static boolean isUserBusy(RuntimeException failure) {
        return failure instanceof ApiException api && api.code() == ErrorCode.USER_BUSY;
    }


    /** 그때의 한도 아래일 때만 compare-and-set 으로 위임 자리를 차지한다. */
    private static final class DelegationSlots {
        private final AtomicInteger active = new AtomicInteger();


        /** 자리 하나를 얻는다. 이미 {@code max} 개를 쓰고 있으면 얻지 못한다. */
        boolean tryAcquire(int max) {
            while (true) {
                int current = active.get();
                if (current >= max) {
                    return false;
                }
                if (active.compareAndSet(current, current + 1)) {
                    return true;
                }
            }
        }


        /** {@link #tryAcquire} 로 얻은 자리를 돌려준다. */
        void release() {
            active.decrementAndGet();
        }
    }
}
