package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.application.dto.ExecutionAdmission;
import com.bifos.assistant.usage.execution.application.dto.ExecutionContextSnapshot;
import com.bifos.assistant.usage.execution.application.port.SubtaskSlots;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import com.bifos.assistant.usage.execution.domain.ExecutionConversation;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.domain.type.ReasoningEffortSource;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 실행을 시작할 때 어느 한도로 셀지 정하고, 통과하면 {@code RUNNING} 줄을 만든다.
 *
 * <p>한도 판정과 하위 작업 배정, 줄의 저장은 같은 사용자 잠금 안에서 끝나야 다음 판정이 이 줄을 센다. 그래서 셋을 한곳에 둔다. 모두 트랜잭션 밖에서
 * 부른다. 만든 뒤의 표시와 종료는 {@link ExecutionRecorder} 와 {@link ExecutionCompletionRecorder} 가 맡는다.
 */
@Service
@RequiredArgsConstructor
public class ExecutionStarter {
    private final Clock clock;
    private final AgentExecutionRepository executions;
    private final UserExecutionLimiter limiter;
    private final ExecutionContextSourceWriter contextSources;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final SubtaskSlots subtaskSlots;
    private final TransactionTemplate transactions;


    AgentExecution record(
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
        ReasoningEffortSource effortSource,
        Long parentSubtaskId,
        ExecutionAdmission given) {
        if (parentExecutionId != null) {
            return limiter.underUserLock(user.id(), () -> recordAdmitted(
                user, conversation, agent, parentExecutionId, rootExecutionId, context, requested, retryOfExecutionId,
                hermesSessionId, delegationKey, modelTier, requestReceivedAt, effortSource,
                subtaskExecutions.findSubtaskId(parentExecutionId), given));
        }
        return recordAdmitted(user, conversation, agent, null, rootExecutionId, context, requested, retryOfExecutionId,
            hermesSessionId, delegationKey, modelTier, requestReceivedAt, effortSource, parentSubtaskId, given);
    }


    private AgentExecution recordAdmitted(
        CurrentUser user, ExecutionConversation conversation, Agent agent, Long parentExecutionId, Long rootExecutionId,
        ExecutionContextSnapshot context, ModelChoice requested, Long retryOfExecutionId, String hermesSessionId,
        DelegationKey delegationKey, ModelTier modelTier, Instant requestReceivedAt, ReasoningEffortSource effortSource,
        Long subtaskId, ExecutionAdmission given) {
        ExecutionAdmission admission = given != null ? given : admissionOf(
            conversation, parentExecutionId, rootExecutionId, delegationKey, subtaskId);
        AgentExecution execution = limiter.admit(
            user.id(),
            admission,
            () -> subtaskSlots.full(user.id(), subtaskId),
            () -> inSubtask(subtaskId, executions.save(base(user, conversation, agent)
                .hermesSessionId(hermesSessionId)
                .delegationKey(delegationKey == null ? null : delegationKey.value())
                .parentExecutionId(parentExecutionId)
                .rootExecutionId(rootExecutionId)
                .retryOfExecutionId(retryOfExecutionId)
                .provider(requested == null ? null : requested.provider())
                .model(requested == null ? null : requested.model())
                .reasoningEffort(requested == null ? null : requested.reasoningEffort())
                .reasoningEffortSource(effortSource)
                .modelTier(modelTier == null ? null : modelTier.name())
                .requestReceivedAt(requestReceivedAt)
                .contextChars(context.contextChars())
                .contextOmittedItems(context.contextOmittedItems())
                .runtimeFingerprint(context.runtimeFingerprint())
                .instructionsHash(context.instructionsHash())
                .fromUnattendedWork(context.fromUnattendedWork())
                .viewOnly(context.viewOnly())
                .quotaScope(quotaScopeOf(context, parentExecutionId))
                .status(ExecutionStatus.RUNNING)
                .build())));
        contextSources.write(execution.id(), context.sources());
        return execution;
    }


    /** 로그인 판단은 원래 실행의 트리로 도구 권한을 정한다. 하위 작업의 실행 수와 결과 조회에는 판단 줄을 넣지 않는다. */
    public AgentExecution startJudgment(
        CurrentUser user, Agent agent, ModelChoice requested, ModelTier tier, String session, ExecutionAdmission admission, AgentExecution origin,
        QuotaScope quotaScope) {
        return limiter.underUserLock(user.id(), () -> recordAdmitted(
            user, null, agent, origin.id(), origin.treeRootId(),
            ExecutionContextSnapshot.ofChars(0L).withOrigin(origin.startedFromUnattendedWork(executions::findById)).withQuotaScope(quotaScope), requested, null, session,
            null, tier, null, effortSource(requested), null, admission));
    }


    /**
     * 부모가 있으면 자식, 대화만 있으면 대화 turn 의 루트, 둘 다 없으면 백그라운드 실행이다. 부모 없이 위임 키가 있는 실행(스킬 맡기기, 비서 중심
     * 대화 스펙 REQ10)은 turn 자리를 쥐지 않으므로 자식처럼 사용자 한도로 센다(ADR-069). 부모가 하위 작업에 딸렸으면 하위 작업 안의
     * 위임이다(docs/features/agent/multi-task-card/design.md 의 「차례 정하기」).
     */
    private ExecutionAdmission admissionOf(
        ExecutionConversation conversation, Long parentExecutionId, Long rootExecutionId, DelegationKey delegationKey,
        Long parentSubtaskId) {
        if (parentExecutionId == null && conversation != null && delegationKey != null) {
            return ExecutionAdmission.CHILD;
        }
        if (parentSubtaskId != null) {
            return ExecutionAdmission.SUBTASK_DESCENDANT;
        }
        if (parentExecutionId != null) {
            Long rootId = rootExecutionId == null ? parentExecutionId : rootExecutionId;
            Long rootConversationId = executions
                .findById(rootId)
                .map(AgentExecution::conversationId)
                .orElse(null);
            if (limiter.isBackgroundConversation(rootConversationId)) {
                return ExecutionAdmission.BACKGROUND_CHILD;
            }
            return ExecutionAdmission.CHILD;
        }
        return conversation != null ? ExecutionAdmission.TURN_ROOT : ExecutionAdmission.BACKGROUND;
    }


    /** 부모가 평가면 맡긴 실행과 판단 실행도 평가다. 그 밖에는 이 실행이 쓰는 계정이다. */
    private QuotaScope quotaScopeOf(ExecutionContextSnapshot context, Long parentExecutionId) {
        QuotaScope parent = parentExecutionId == null ? null
            : executions.findById(parentExecutionId).map(AgentExecution::quotaScope).orElse(null);
        return QuotaScope.following(parent, context.quotaScope());
    }


    /** 하위 작업 안에서 맡긴 실행이면 부모의 하위 작업을 같은 잠금 안에서 적는다. 그래야 다음 판정이 이 줄을 4자리에 센다. */
    private AgentExecution inSubtask(Long subtaskId, AgentExecution saved) {
        if (subtaskId != null) {
            transactions.executeWithoutResult(status -> subtaskExecutions.assign(saved.id(), subtaskId));
        }
        return saved;
    }


    /**
     * 보낸 effort 의 출처다. 보낸 값이 있으면 {@code REQUESTED} 다.
     *
     * <p>에이전트 기본 effort 는 없어졌으므로 새 실행에 {@code AGENT_DEFAULT} 를 적지 않는다. 옛 기록의 값은 그대로 둔다.
     */
    static ReasoningEffortSource effortSource(ModelChoice requested) {
        return requested == null || requested.reasoningEffort() == null
            ? ReasoningEffortSource.UNKNOWN
            : ReasoningEffortSource.REQUESTED;
    }


    private AgentExecution.Builder base(CurrentUser user, ExecutionConversation conversation, Agent agent) {
        return AgentExecution.builder()
            .userId(user.id())
            .conversationId(conversation == null ? null : conversation.id())
            .agentId(agent.id())
            .profileName(agent.runtimeTarget().unit())
            .runtime(agent.runtimeTarget().kind())
            .costMode(agent.costMode())
            .startedAt(clock.instant());
    }
}
