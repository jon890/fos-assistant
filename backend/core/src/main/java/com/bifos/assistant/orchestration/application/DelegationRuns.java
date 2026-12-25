package com.bifos.assistant.orchestration.application;

import com.bifos.assistant.orchestration.application.dto.RunInput;
import com.bifos.assistant.usage.tree.application.dto.RunOrigin;
import com.bifos.assistant.orchestration.domain.RunningDelegation;
import com.bifos.assistant.orchestration.domain.Handoff;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.nextturn.application.dto.DelegationFinished;
import com.bifos.assistant.chat.nextturn.application.dto.DelegationStarted;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.orchestration.application.dto.AgentRun;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;

/** 위임 실행의 등록, 중지와 종료 정리 및 서버 전체 실행 자리를 함께 소유한다. */
@Slf4j
final class DelegationRuns {

    private final ChildExecutionRunner children;
    private final TurnCancellation turns;
    private final AgentRuntimes runtimes;
    private final ApplicationEventPublisher events;
    private final ProactiveCheckGuard checkGuard;
    private final AgentService agents;

    /** 도는 실행의 중지 표시와 run 참조다. 서버가 다시 뜬 뒤 남은 실행은 기동 정리가 맡는다. */
    private final ConcurrentHashMap<Long, RunningDelegation> running = new ConcurrentHashMap<>();

    /** 실행을 끝까지 돈 가상 스레드가 돌려주는 서버 전체 위임 자리다. */
    private final DelegationSlots activeDelegations = new DelegationSlots();


    DelegationRuns(
        ChildExecutionRunner children,
        TurnCancellation turns,
        AgentRuntimes runtimes,
        ApplicationEventPublisher events,
        ProactiveCheckGuard checkGuard,
        AgentService agents) {
        this.children = children;
        this.turns = turns;
        this.runtimes = runtimes;
        this.events = events;
        this.checkGuard = checkGuard;
        this.agents = agents;
    }


    boolean tryAcquire(int maxActive) {
        return activeDelegations.tryAcquire(maxActive);
    }


    void release() {
        activeDelegations.release();
    }


    RunningDelegation find(Long executionId) {
        return running.get(executionId);
    }


    /** origin 이 속한 살펴보기가 아직 {@code RUNNING} 인가. 살펴보기 트리가 아니면 거짓이다. */
    boolean checkRunning(AgentExecution origin) {
        return checkGuard
            .checkOf(origin)
            .map(check -> check.status() == CheckStatus.RUNNING)
            .orElse(false);
    }


    /**
     * 가상 스레드에서 위임을 돌리고 어떤 경로로 끝나도 자리를 돌려준다.
     * 살펴보기가 줄을 만들기 전에 끝나면 {@code CHECK_LIMIT} 로 거절한다. 일로 올라온 실행은 원래 turn 중지에서 뗀다.
     */
    void run(
        CurrentUser user,
        Conversation conversation,
        AgentExecution origin,
        Agent agent,
        RunInput input,
        DelegationKey delegationKey,
        boolean checkTree,
        Handoff handoff) {
        run(user, conversation, origin, agent, input, delegationKey, checkTree, RunSession.fresh(), execution -> {
        }, session -> {
        }, handoff, RunOrigin.INHERITED);
    }


    /**
     * {@link #run(CurrentUser, Conversation, AgentExecution, Agent, RunInput, DelegationKey, boolean, Handoff)} 와 같되 정해 둔 session 으로 돌고,
     * 실행 줄이 생긴 직후 기다리는 쪽을 깨우기 전에 {@code onRowCreated} 를 부른다. 하위 작업의 실행이 쓴다.
     *
     * @param onSession 실행이 끝나 Hermes 가 알려 준 session 을 받는다. 끝 사건({@code DelegationFinished})보다 먼저 불러, 이어서 다시 실행하는
     * 시도가 바뀐 session 을 읽게 한다. 실행 줄을 만들지 못했으면 부르지 않는다
     * @param known 부모와 상관없이 부르는 쪽이 아는 출처. 거짓인 값은 부모의 값을 물려받는다
     */
    void run(
        CurrentUser user,
        Conversation conversation,
        AgentExecution origin,
        Agent agent,
        RunInput input,
        DelegationKey delegationKey,
        boolean checkTree,
        RunSession session,
        Consumer<AgentExecution> onRowCreated,
        Consumer<String> onSession,
        Handoff handoff,
        RunOrigin known) {
        Long rootId = origin.treeRootId();
        RunningDelegation delegation = new RunningDelegation(agent.runtimeTarget(), input.stored());
        RuntimeException failure = null;
        try {
            if (checkTree && !checkRunning(origin)) {
                handoff.markCheckEnded();
                return;
            }
            // 브리핑과 비서 제안 자식의 중지는 종료 리스너가 질문 저장과 같은 사용자 잠금에서 정한다.
            boolean briefing = checkTree && checkGuard.choosesDelegatesTree(origin);
            AgentRun ran = children.delegate(
                user,
                conversation,
                origin,
                agent,
                input,
                delegationKey,
                session,
                execution -> {
                    // 번호를 돌려받은 쪽이 곧바로 멈출 수 있게, 요청 스레드를 깨우기 전에 중지 표시를 등록한다.
                    delegation.bindExecution(execution.id());
                    running.put(execution.id(), delegation);
                    onRowCreated.accept(execution);
                    handoff.onRowCreated(execution);
                    publishStarted(conversation, execution.id());
                },
                (execution, runId) -> {
                    handoff.markSubmitted();
                    if (delegation.attachRun(runId)) {
                        sendStop(delegation, runId);
                    }
                    if (!briefing && !delegation.detachedFromTurn()) {
                        turns.trackRun(rootId, agent.runtimeTarget(), runId);
                    }
                    if (delegation.detachedFromTurn()) {
                        turns.untrackRun(rootId, runId);
                    }
                },
                () -> handoff.abandoned() || delegation.stopRequested()
                    || !briefing && !delegation.detachedFromTurn() && rootTurnStopped(rootId),
                known);
            acceptSession(onSession, ran);
        } catch (DataIntegrityViolationException ex) {
            failure = ex;
            log.info("같은 위임 키의 실행 줄이 먼저 저장됐다 originExecutionId={}", origin.id());
        } catch (RuntimeException ex) {
            failure = ex;
            if (isUserBusy(ex)) {
                log.info("사용자 실행 한도에 닿아 위임 실행을 시작하지 않았다 originExecutionId={}", origin.id());
            } else {
                log.warn("위임 실행이 예외로 끝났다 originExecutionId={}", origin.id(), ex);
            }
        } finally {
            Long executionId = delegation.executionId();
            if (executionId != null) {
                running.remove(executionId, delegation);
            }
            String runId = delegation.runId();
            if (runId != null) {
                // 끝난 run 을 turn 중지가 다시 멈추지 않게 뗀다.
                turns.untrackRun(rootId, runId);
            }
            delegation.markEnded();
            activeDelegations.release();
            handoff.markEnded(failure);
            if (executionId != null) {
                publishFinished(conversation, executionId);
            }
        }
    }


    /**
     * 부모 없는 위임 실행 하나를 끝까지 돌린다. 사람이 {@code /} 목록으로 스킬을 맡긴 길과 예약 작업의 같은 지시가 쓴다(비서 중심 대화 스펙 REQ10).
     *
     * <p>{@link #run} 과 같이 어떻게 끝나든 전체 한도 자리를 돌려주고 기다리는 쪽을 깨우며 시작과 끝 사건을 낸다. 루트 turn 이 없어 turn 중지에
     * 붙이지 않는다. 부르는 쪽이 {@link #tryAcquire} 로 자리를 얻은 뒤 부른다.
     *
     * @param evaluation 품질 평가가 만든 예약 작업이 부른다
     * @param onRowCreated 실행 줄이 생긴 직후, 기다리는 쪽을 깨우기 전에 부른다. 질문을 잇는 일 같은 것을 한다
     */
    void runUnparented(
        CurrentUser user,
        Conversation conversation,
        Agent agent,
        RunInput input,
        DelegationKey delegationKey,
        ModelTier tier,
        boolean unattended,
        boolean evaluation,
        Consumer<AgentExecution> onRowCreated,
        Handoff handoff) {
        runUnparented(user, conversation, agent, input, delegationKey, tier, unattended, RunSession.fresh(), onRowCreated, session -> {
        }, handoff, false, null, new RunOrigin(unattended, unattended, evaluation));
    }


    /**
     * {@link #runUnparented(CurrentUser, Conversation, Agent, RunInput, DelegationKey, ModelTier, boolean, boolean, Consumer, Handoff)} 와 같되 정해 둔
     * session 으로 돈다. 맡긴 답이 없는 하위 작업({@code /} 스킬로 맡긴 일)이 쓴다. {@code onSession} 은 {@link #run} 과 같다.
     *
     * @param known 부르는 쪽이 아는 출처. 실행 줄에 적을 값이다
     */
    void runUnparented(
        CurrentUser user,
        Conversation conversation,
        Agent agent,
        RunInput input,
        DelegationKey delegationKey,
        ModelTier tier,
        boolean unattended,
        RunSession session,
        Consumer<AgentExecution> onRowCreated,
        Consumer<String> onSession,
        Handoff handoff,
        boolean memoryReadOnly,
        Long resumedGrandchildOf,
        RunOrigin known) {
        RunningDelegation delegation = new RunningDelegation(agent.runtimeTarget(), input.stored());
        RuntimeException failure = null;
        try {
            AgentRun ran = children.runUnparented(
                user,
                conversation,
                agent,
                input,
                delegationKey,
                tier,
                unattended,
                session,
                execution -> {
                    delegation.bindExecution(execution.id());
                    running.put(execution.id(), delegation);
                    onRowCreated.accept(execution);
                    handoff.onRowCreated(execution);
                    publishStarted(conversation, execution.id());
                },
                (execution, runId) -> {
                    handoff.markSubmitted();
                    if (delegation.attachRun(runId)) {
                        sendStop(delegation, runId);
                    }
                },
                () -> handoff.abandoned() || delegation.stopRequested(), memoryReadOnly, resumedGrandchildOf, known);
            acceptSession(onSession, ran);
        } catch (RuntimeException ex) {
            failure = ex;
            if (isUserBusy(ex)) {
                log.info("사용자 실행 한도에 닿아 스킬 맡기기를 시작하지 않았다 conversationId={}", conversation.id());
            } else {
                log.warn("스킬 맡기기 실행이 예외로 끝났다 conversationId={}", conversation.id(), ex);
            }
        } finally {
            Long executionId = delegation.executionId();
            if (executionId != null) {
                running.remove(executionId, delegation);
            }
            delegation.markEnded();
            activeDelegations.release();
            handoff.markEnded(failure);
            if (executionId != null) {
                publishFinished(conversation, executionId);
            }
        }
    }


    /** 끝난 실행의 session 을 넘긴다. 받는 쪽의 예외가 실행의 정리를 막지 않게 로그만 남긴다. */
    private static void acceptSession(Consumer<String> onSession, AgentRun ran) {
        if (ran == null || ran.sessionId() == null) {
            return;
        }
        try {
            onSession.accept(ran.sessionId());
        } catch (RuntimeException ex) {
            log.warn("끝난 위임 실행의 session 을 넘기지 못했다", ex);
        }
    }


    /**
     * 위임 실행이 끝났다고 알린다. 받는 쪽이 부모 대화에 전할지 정한다.
     *
     * <p>받는 쪽의 예외가 이 실행의 정리를 막지 않게, 알리다 난 예외는 경고 로그만 남긴다. 대화 번호도 이 안에서 읽는다.
     * 대화가 없어 난 예외가 실행 스레드의 정리 블록 밖으로 나가지 않게 하기 위해서다.
     */
    private void publishFinished(Conversation conversation, Long executionId) {
        try {
            events.publishEvent(new DelegationFinished(conversation.id(), executionId));
        } catch (RuntimeException ex) {
            log.warn("위임 실행이 끝났다고 알리지 못했다 executionId={}", executionId, ex);
        }
    }


    /**
     * 위임 실행 줄이 생겼다고 알린다. 받는 쪽이 대화 화면에 맡긴 줄을 보인다. 요청 스레드를 깨운 뒤 부르므로 받는 쪽이 늦어도
     * {@code agent_delegate} 의 응답을 늦추지 않는다. 알리다 난 예외는 경고 로그만 남긴다.
     */
    private void publishStarted(Conversation conversation, Long executionId) {
        try {
            events.publishEvent(new DelegationStarted(conversation.id(), executionId));
        } catch (RuntimeException ex) {
            log.warn("위임 실행이 시작했다고 알리지 못했다 executionId={}", executionId, ex);
        }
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


    String taskOf(Long executionId) {
        RunningDelegation delegation = find(executionId);
        return delegation == null ? "" : delegation.task();
    }


    /** 올라온 일의 실행은 원래 turn 중지에서 뗀다. */
    void detachFromTurn(AgentExecution top, List<AgentExecution> tree) {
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
    void markStopping(AgentExecution execution) {
        RunningDelegation delegation = find(execution.id());
        if (delegation != null) {
            delegation.requestStop();
        }
    }


    /** 그 실행이 이 서버에서 돌고 중지 표시가 켜졌는가. 그만두는 중인 실행이 새로 맡기지 못하게 한다. */
    boolean stopping(AgentExecution execution) {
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
    static Set<Long> idsUnder(Long executionId, List<AgentExecution> tree) {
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


    /**
     * 사용자가 루트 turn 을 멈췄는지 본다.
     *
     * <p>중지 버튼을 누른 것만으로는 멈춘 것으로 보지 않는다. Hermes 가 중지를 받아들여 확정된 뒤에만 참이다. 중지를 보내지
     * 못하면 turn 은 원래대로 돌아가는데, 그 사이에 이 실행이 끝나면 멀쩡한 답을 CANCELLED 로 적게 된다. 루트 turn 에 붙은
     * run 이 하나도 없어 Hermes 에 보낼 곳이 없는 중지는 확정을 기다리지 않고 참이다.
     */
    private boolean rootTurnStopped(Long rootId) {
        return turns.isStopConfirmed(rootId) || turns.shouldStopBeforeSubmit(rootId);
    }


    static boolean isUserBusy(RuntimeException failure) {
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
