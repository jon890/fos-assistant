package com.bifos.assistant.usage.execution.application.dto;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import com.bifos.assistant.usage.execution.domain.ExecutionConversation;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.domain.type.ReasoningEffortSource;
import java.time.Instant;

/**
 * 시작할 실행 하나다. 시작할 때 적을 칸을 더하면 이 값과 {@code ExecutionStarter} 만 고친다.
 *
 * @param conversation 속한 대화. 대화 없이 도는 실행이면 null
 * @param parentExecutionId 맡긴 실행. 없으면 null
 * @param rootExecutionId 실행 트리의 루트. 없으면 null
 * @param requested 고른 provider, 모델, effort. 정하지 못했으면 null
 * @param retryOfExecutionId 다른 모델로 넘기던 때의 직전 실행. 지금은 늘 null 이다
 * @param hermesSessionId 실행 줄에 적을 Hermes session. 없으면 null
 * @param delegationKey 위임이 아니면 null
 * @param modelTier 고른 모델 단계. 없으면 null
 * @param requestReceivedAt 요청을 받은 시각. 없으면 null
 * @param subtaskId 이 실행이 딸릴 하위 작업. 없으면 null
 * @param admission 부르는 쪽이 정한 한도 자리. null 이면 대화와 부모, 하위 작업으로 정한다
 */
public record ExecutionStart(
    CurrentUser user,
    ExecutionConversation conversation,
    Agent agent,
    Long parentExecutionId,
    Long rootExecutionId,
    ExecutionContextSnapshot context,
    ModelChoice requested,
    Long retryOfExecutionId,
    String hermesSessionId,
    DelegationKey delegationKey,
    ModelTier modelTier,
    Instant requestReceivedAt,
    Long subtaskId,
    ExecutionAdmission admission) {

    /** 대화 없이 도는 실행이다. 실행 트리에 들지 않고, 사람이 시작한 일이 아니라고 적는다. */
    public static ExecutionStart detached(
        CurrentUser user, Agent agent, ModelChoice requested, ModelTier modelTier, String hermesSessionId, ExecutionAdmission admission,
        QuotaScope quotaScope) {
        return new ExecutionStart(
            user, null, agent, null, null, withoutContext(true, quotaScope), requested, null, hermesSessionId, null, modelTier, null, null, admission);
    }


    /**
     * 원래 실행의 트리에서 도는 로그인 판단이다. 대화와 하위 작업에는 딸리지 않는다.
     *
     * @param fromUnattendedWork 원래 실행이 사람이 시작하지 않은 일에서 나왔는가
     */
    public static ExecutionStart judgment(
        CurrentUser user, Agent agent, ModelChoice requested, ModelTier modelTier, String hermesSessionId, ExecutionAdmission admission,
        AgentExecution origin, boolean fromUnattendedWork, QuotaScope quotaScope) {
        return new ExecutionStart(
            user, null, agent, origin.id(), origin.treeRootId(), withoutContext(fromUnattendedWork, quotaScope), requested, null, hermesSessionId, null,
            modelTier, null, null, admission);
    }


    /** 그 하위 작업에 딸린 새 값을 낸다. */
    public ExecutionStart inSubtask(Long subtask) {
        return new ExecutionStart(
            user, conversation, agent, parentExecutionId, rootExecutionId, context, requested, retryOfExecutionId, hermesSessionId, delegationKey,
            modelTier, requestReceivedAt, subtask, admission);
    }


    /**
     * 보낸 effort 의 출처다. 보낸 값이 있으면 {@code REQUESTED} 다.
     *
     * <p>에이전트 기본 effort 는 없어졌으므로 새 실행에 {@code AGENT_DEFAULT} 를 적지 않는다. 옛 기록의 값은 그대로 둔다.
     */
    public ReasoningEffortSource effortSource() {
        return requested == null || requested.reasoningEffort() == null
            ? ReasoningEffortSource.UNKNOWN
            : ReasoningEffortSource.REQUESTED;
    }


    private static ExecutionContextSnapshot withoutContext(boolean fromUnattendedWork, QuotaScope quotaScope) {
        return ExecutionContextSnapshot.ofChars(0L).withOrigin(fromUnattendedWork).withQuotaScope(quotaScope);
    }
}
