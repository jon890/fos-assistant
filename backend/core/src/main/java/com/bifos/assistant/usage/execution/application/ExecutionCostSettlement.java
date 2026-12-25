package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.usage.execution.application.dto.ModelRoundTrip;
import com.bifos.assistant.usage.execution.application.dto.ModelSessionTrace;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.SettledUsage;
import com.bifos.assistant.usage.execution.domain.type.CostBasis;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.pricing.application.CostEstimator;
import com.bifos.assistant.usage.pricing.domain.ExecutionCost;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 끝난 실행의 토큰과 금액을 정한다(ADR-20261224 / cost-settlement).
 *
 * <p>실행이 끝날 때 한 번 세고, 그 뒤에 모델 왕복이 오면 다시 센다. 왕복은 비동기로 와서 종료보다 늦을 수 있고, 결과를 받지 못하고
 * 끝난 실행은 전체 사용량이 없어 왕복이 하나뿐인 근거다. 하위 에이전트 session 의 왕복은 세지 않는다. 그 금액은 하위 에이전트 원장이 갖는다.
 *
 * <p>Hermes 의 전체 사용량에는 캐시 양이 없어 그대로 환산하면 캐시 할인 전 금액이 된다. 왕복이 더 올 수 있으면 받은 왕복의 금액만 적고
 * ({@link CostBasis#AWAITING_CALLS}), 끝내 오지 않으면 {@link WaitingCostCloser} 가 모자란 토큰만 더해 확정한다.
 *
 * <p>부르는 쪽은 트랜잭션의 첫 조회로 {@link AgentExecutionRepository#lockById} 를 부르고 그 줄을 넘긴다. 앞에서 일반 조회를 하면 MySQL 의
 * 반복 읽기가 그 사이 저장된 왕복을 감춘다.
 */
@Service
@RequiredArgsConstructor
public class ExecutionCostSettlement {
    private final AgentExecutionRepository executions;
    private final ModelRoundTrips roundTrips;
    private final CostEstimator costs;


    /**
     * 끝나는 실행을 정산한다. 잠근 줄의 상태를 바꾸기 전에 부른다.
     *
     * <p>정산 근거 없이 이미 끝난 줄은 이 규칙이 생기기 전의 실행이다. 새 사용량이 없으면 적힌 금액을 그대로 둔다.
     *
     * @param locked 잠근 실행 줄. 정산한 값을 이 객체에도 맞춘다
     * @param provider 실제로 돈 provider
     * @param model 실제로 돈 모델
     * @param reported Hermes 가 준 전체 사용량. 받지 못했으면 null
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void close(AgentExecution locked, String provider, String model, TokenUsage reported) {
        if (reported == null || reported.equals(TokenUsage.empty())) {
            if (locked.status() == ExecutionStatus.RUNNING || locked.costBasis() != null) {
                settle(locked, provider, model, known(locked), false, waiting(locked));
            }
            return;
        }
        settle(locked, provider, model, reported, true, receivesCalls(locked));
    }


    /** 끝난 실행에 왕복이 더 왔을 때 다시 정산한다. 도는 실행과 정산 근거 없이 끝난 실행은 그대로 둔다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void resettle(AgentExecution locked) {
        if (locked.status() == ExecutionStatus.RUNNING || locked.costBasis() == null) {
            return;
        }
        settle(locked, locked.provider(), locked.model(), known(locked), false, waiting(locked));
    }


    /** 기다리던 왕복이 끝내 오지 않은 실행을 받은 왕복과 전체에서 모자란 토큰으로 확정한다. 이미 확정된 실행은 그대로 둔다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void stopWaiting(AgentExecution locked) {
        if (waiting(locked)) {
            settle(locked, locked.provider(), locked.model(), known(locked), false, false);
        }
    }


    private static boolean waiting(AgentExecution locked) {
        return locked.costBasis() == CostBasis.AWAITING_CALLS;
    }


    /** 왕복이 붙는 실행인가. 왕복은 Hermes session 으로 실행을 찾으므로 session 없이 돈 실행에는 오지 않는다. */
    private static boolean receivesCalls(AgentExecution locked) {
        return locked.runtime() == RuntimeKind.HERMES && locked.hermesSessionId() != null;
    }


    /**
     * 적힌 토큰 가운데 하한으로 믿을 값이다. 일부 왕복의 토큰은 받은 호출의 합일 뿐이라 전체 사용량으로 쓰지 않는다.
     */
    private static TokenUsage known(AgentExecution locked) {
        return locked.costBasis() == CostBasis.PARTIAL_CALLS ? null : locked.tokens();
    }


    /**
     * @param fresh 새 전체 사용량을 받았는가. 거짓이고 근거와 토큰이 그대로면 금액과 가격표 버전을 다시 적지 않는다
     * @param expecting 왕복이 더 올 수 있어 기다리는가
     */
    private void settle(
        AgentExecution locked, String provider, String model, TokenUsage total, boolean fresh, boolean expecting) {
        List<ModelSessionTrace> own = roundTrips.sessions(locked.id()).stream().filter(session -> !session.child()).toList();
        List<TokenUsage> calls = own.stream().flatMap(session -> session.calls().stream()).map(ExecutionCostSettlement::usage).toList();
        // 완전한 왕복으로 센 줄에 처음 보는 호출이 더 오면 받은 호출 전부로 다시 센다. 다시 물은 run 이 사용량 없이 끝나면 첫 run 의 호출만으로
        // 완전해 보인다.
        boolean complete = !fresh && locked.costBasis() == CostBasis.COMPLETE_CALLS
            || !own.isEmpty() && own.stream().allMatch(ModelSessionTrace::complete);
        SettledUsage settled = SettledUsage.choose(total, calls, complete, expecting);
        // 기다리는 동안과 모자란 토큰을 더해 셀 때는 근거와 토큰이 그대로여도 새 왕복이 금액을 바꾼다
        boolean mixed = settled.basis() == CostBasis.AWAITING_CALLS || settled.basis() == CostBasis.TOTAL_USAGE && settled.calls().size() > 1;
        if (!fresh && !mixed && settled.basis() == locked.costBasis() && settled.tokens().equals(locked.tokens())) {
            return;
        }
        ExecutionCost cost = costs.estimate(provider, model, settled.calls(), locked.costMode());
        TokenUsage tokens = settled.tokens();
        executions.updateSettlement(
            locked.id(), settled.basis(),
            tokens.inputTokens(), tokens.cachedInputTokens(), tokens.outputTokens(), tokens.totalTokens(),
            cost.estimatedMicros(), cost.actualMicros(), cost.currency(), cost.pricingVersion());
        locked.settled(settled.basis(), tokens, cost);
    }


    private static TokenUsage usage(ModelRoundTrip call) {
        return new TokenUsage(call.inputTokens(), call.cacheReadTokens(), call.outputTokens(), null);
    }
}
