package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.usage.execution.application.dto.ExecutionContextSnapshot;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.dto.SessionRuntime;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.application.dto.ExecutionAdmission;
import com.bifos.assistant.usage.execution.application.port.SubtaskSlots;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import com.bifos.assistant.usage.execution.domain.ExecutionConversation;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.domain.type.ReasoningEffortSource;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionObservationRepository;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 에이전트 turn 하나를 한 줄로 남긴다. 그래야 사용량을 사용자, 모델, provider 로 되짚을 수 있다.
 *
 * <p>완료 기록 서비스는 실행이 끝날 때 비용을 정산하고 쓴 가격표와 함께 저장한다. 끝난 뒤에 온 모델 왕복은 {@link ModelTraceWriter} 가
 * 다시 정산한다. 조회할 때 다시 계산하면 가격이 바뀔 때 지난달 합계가 따라 움직인다.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class ExecutionRecorder {
    private final Clock clock;

    private final AgentExecutionRepository executions;
    private final UserExecutionLimiter limiter;
    private final ExecutionContextSourceWriter contextSources;
    private final ExecutionCompletionRecorder completion;
    private final ExecutionObservationRepository observations;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final SubtaskSlots subtaskSlots;
    private final TransactionTemplate transactions;


    /**
     * 실행을 RUNNING 으로 만들어 돌려준다. 부모가 없으면 parent 와 root 는 null 이다.
     *
     * <p>사용자 실행 한도에 닿으면 {@code USER_BUSY} 를 던지고 줄을 만들지 않는다. 트랜잭션 밖에서 부른다.
     */
    public AgentExecution start(
        CurrentUser user,
        ExecutionConversation conversation,
        Agent agent,
        Long parentExecutionId,
        Long rootExecutionId,
        Long contextChars) {
        return start(
            user,
            conversation,
            agent,
            parentExecutionId,
            rootExecutionId,
            ExecutionContextSnapshot.ofChars(contextChars));
    }


    /**
     * 실행 당시의 상태를 함께 적으며 RUNNING 으로 만들어 돌려준다.
     *
     * <p>사용자 실행 한도에 닿으면 {@code USER_BUSY} 를 던지고 줄을 만들지 않는다. 트랜잭션 밖에서 부른다.
     */
    public AgentExecution start(
        CurrentUser user,
        ExecutionConversation conversation,
        Agent agent,
        Long parentExecutionId,
        Long rootExecutionId,
        ExecutionContextSnapshot context) {
        return start(user, conversation, agent, parentExecutionId, rootExecutionId, context, null, null, null);
    }


    /**
     * 대화가 고른 모델과 effort 를 실행에 적어 실패한 실행도 어떤 설정으로 시도했는지 남긴다.
     *
     * @param requested 대화가 고른 provider, 모델, effort. null 이면 기본값으로 본다
     * @param retryOfExecutionId 지금은 늘 null 이다. provider 가 막히면 다른 모델로 넘기던 때 채우던 칸이고,
     * 넘김이 없어진 뒤로는 채우지 않는다. 그 전에 남은 실행 기록을 읽으려고 칸과 인자를 남겨 둔다
     * @param hermesSessionId 이 실행 줄에 적을 Hermes session. 제출하기 전에 적힌다. 대화 turn 은 그 대화의
     * 루트 session 이라 Hermes 에 보내는 값과 다를 수 있다(ADR-031). 없으면 null 이다
     */
    public AgentExecution start(
        CurrentUser user,
        ExecutionConversation conversation,
        Agent agent,
        Long parentExecutionId,
        Long rootExecutionId,
        ExecutionContextSnapshot context,
        ModelChoice requested,
        Long retryOfExecutionId,
        String hermesSessionId) {
        return start(
            user,
            conversation,
            agent,
            parentExecutionId,
            rootExecutionId,
            context,
            requested,
            retryOfExecutionId,
            hermesSessionId,
            null);
    }


    /**
     * 다른 에이전트에게 맡긴 실행을 {@code delegation_key} 와 함께 RUNNING 으로 만들어 돌려준다.
     *
     * <p>키를 처음 만들 때 함께 적어야 유일 제약이 같은 호출의 두 번째 줄을 막는다. 뒤에 붙이면 두 요청이 모두
     * 줄을 만든 뒤에야 걸린다. 같은 키의 줄이 이미 있으면 저장이 {@code DataIntegrityViolationException} 으로
     * 실패하고, 부르는 쪽이 그 키로 먼저 저장된 줄을 다시 읽는다.
     *
     * <p>사용자 실행 한도에 닿으면 {@code USER_BUSY} 를 던지고 줄을 만들지 않는다. 트랜잭션 밖에서 부른다.
     *
     * @param delegationKey 위임이 아니면 null 이다
     */
    public AgentExecution start(
        CurrentUser user,
        ExecutionConversation conversation,
        Agent agent,
        Long parentExecutionId,
        Long rootExecutionId,
        ExecutionContextSnapshot context,
        ModelChoice requested,
        Long retryOfExecutionId,
        String hermesSessionId,
        DelegationKey delegationKey) {
        return start(
            user,
            conversation,
            agent,
            parentExecutionId,
            rootExecutionId,
            context,
            requested,
            retryOfExecutionId,
            hermesSessionId,
            delegationKey,
            null,
            null);
    }


    /**
     * 보낸 effort 의 출처다. 보낸 값이 있으면 {@code REQUESTED} 다.
     *
     * <p>에이전트 기본 effort 는 없어졌으므로 새 실행에 {@code AGENT_DEFAULT} 를 적지 않는다. 옛 기록의 값은 그대로 둔다.
     */
    private static ReasoningEffortSource effortSource(ModelChoice requested) {
        return requested == null || requested.reasoningEffort() == null
            ? ReasoningEffortSource.UNKNOWN
            : ReasoningEffortSource.REQUESTED;
    }


    /**
     * 요청을 받은 시각과 대화가 고른 단계를 실행 줄에 복사한다.
     *
     * <p>부모가 있으면 흐름 단계나 위임 자식으로, 대화만 있으면 대화 turn 의 루트로, 둘 다 없으면 백그라운드 실행으로
     * 사용자 실행 한도를 본다(ADR-069). 사용자 실행 한도에 닿으면 {@code USER_BUSY} 를 던지고 줄을 만들지 않는다. 트랜잭션 밖에서 부른다.
     */
    public AgentExecution start(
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
        Instant requestReceivedAt) {
        return record(
            user,
            conversation,
            agent,
            parentExecutionId,
            rootExecutionId,
            context,
            requested,
            retryOfExecutionId,
            hermesSessionId,
            delegationKey,
            modelTier,
            requestReceivedAt,
            effortSource(requested),
            null,
            null);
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


    private AgentExecution record(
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
     * 속한 대화 없이 도는 실행을 RUNNING 으로 만들어 돌려준다.
     *
     * <p>추천 질문을 만드는 실행처럼 turn 이 아닌 실행이 쓴다. 대화, 부모, 루트, session 을 비우고 문맥 글자
     * 수는 0 으로 적는다. 보낸 모델 선택은 {@code requested} 로, 고른 칸은 {@code modelTier} 로 적는다.
     *
     * <p>사용자 실행 한도는 백그라운드 실행으로 본다. 사용자 실행 한도에 닿으면 {@code USER_BUSY} 를 던지고 줄을 만들지 않는다. 트랜잭션 밖에서 부른다.
     *
     * @param requested Hermes 에 보낸 provider, 모델, effort
     * @param modelTier 사용자 기본 칸이나 그룹 기본 칸으로 정했으면 실제로 돈 칸이고, 칸이 모두 비어 profile 의 기본 모델로 돌면 null
     * @param quotaScope 하루 한도의 어느 쪽에 드는지. 모델을 정하지 못했으면 null
     */
    public AgentExecution startDetached(CurrentUser user, Agent agent, ModelChoice requested, ModelTier modelTier, QuotaScope quotaScope) {
        return start(
            user,
            null,
            agent,
            null,
            null,
            detachedContext(quotaScope),
            requested,
            null,
            null,
            null,
            modelTier,
            null);
    }


    /**
     * 대화 없이 도는 실행을 Control Plane 이 정한 session 과 한도 자리로 RUNNING 으로 만든다. 대화, 부모, 루트를 비워 실행 트리에 들지 않는다.
     * 사용자 실행 한도에 닿으면 {@code USER_BUSY} 를 던지고 줄을 만들지 않는다. 트랜잭션 밖에서 부른다.
     */
    public AgentExecution startDetached(
        CurrentUser user, Agent agent, ModelChoice requested, ModelTier modelTier, String hermesSessionId, ExecutionAdmission admission,
        QuotaScope quotaScope) {
        return record(user, null, agent, null, null, detachedContext(quotaScope), requested, null, hermesSessionId, null, modelTier, null,
            effortSource(requested), null, admission);
    }


    /** 대화 없이 도는 실행의 상태다. 사람이 시작한 일이 아니라고 적는다. */
    private static ExecutionContextSnapshot detachedContext(QuotaScope quotaScope) {
        return ExecutionContextSnapshot.ofChars(0L).withOrigin(true).withQuotaScope(quotaScope);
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


    /** 부모 없이 이어 가는 손자는 하위 작업 안의 위임 자리로 센다. */
    public AgentExecution resumeUnparentedGrandchild(
        CurrentUser user, ExecutionConversation conversation, Agent agent, ExecutionContextSnapshot context, ModelChoice requested,
        String session, DelegationKey key, ModelTier tier, Instant receivedAt, Long subtaskId) {
        return record(user, conversation, agent, null, null, context, requested, null, session, key, tier, receivedAt,
            effortSource(requested), subtaskId, ExecutionAdmission.SUBTASK_DESCENDANT);
    }


    /** 제출 직후 run 번호를 붙인다. */
    public void attachRunId(AgentExecution execution, String hermesRunId) {
        execution.attachRunId(hermesRunId);
        executions.save(execution);
    }


    /** Hermes 제출 직전 시각을 실행 줄에 남긴다. 처음 적는 시각을 저장하지 못하면 되돌려, 뒤에 실패로 닫는 저장이 제출 시각을 남기지 않게 한다. */
    public void markSubmitted(AgentExecution execution) {
        boolean first = execution.submittedAt() == null;
        execution.markSubmitted(clock.instant());
        try {
            executions.save(execution);
        } catch (RuntimeException ex) {
            if (first) {
                execution.undoSubmitted();
            }
            throw ex;
        }
    }


    /** 사건 수집을 시작하기 전에 저장한다. 재기동 중 끊기면 수집 완료로 오인하지 않는다. */
    public void beginEventObservation(AgentExecution execution) {
        execution.beginEventObservation();
        saveEventObservation(execution);
    }


    /** 관측 실패가 답과 확인한 사용량의 저장을 막지 않는다. */
    public void finishEventObservation(AgentExecution execution, boolean complete) {
        if (execution.finishEventObservation(complete)) {
            saveEventObservation(execution);
        }
    }


    /** 결과를 먼저 저장한 자식의 관측 상태만 갱신한다. 후속 수집 쪽이 연 트랜잭션 안에서 부른다. */
    public int completeLateEventObservation(Long executionId) {
        return observations.completeLateEventObservation(executionId);
    }


    /** 다시 붙을 실행의 관측을 닫는다. 부르는 쪽이 연 트랜잭션 안에서 부른다. */
    public int interruptEventObservation(Long executionId) {
        return observations.interruptEventObservation(executionId);
    }


    private void saveEventObservation(AgentExecution execution) {
        try {
            executions.save(execution);
        } catch (RuntimeException ex) {
            execution.finishEventObservation(false);
            log.warn("사건 관측 상태를 저장하지 못했다 executionId={}", execution.id(), ex);
        }
    }


    /** 최초 assistant delta 수신 시각만 남긴다. */
    public void markFirstDelta(AgentExecution execution) {
        if (execution.markFirstDelta(clock.instant())) {
            executions.save(execution);
        }
    }


    /**
     * 끝난 실행을 SUCCEEDED 로 갱신한다.
     *
     * <p>기록할 provider 와 모델은 완료 기록 서비스가 고른다. v0.21.5 의 실행 {@code runtime} 이 짝을 주면 그것을,
     * 아니면 세션 조회와 대화가 고른 값으로 채운다. 모두 읽지 못해도 실행은 성공으로 남긴다. 모델 이름을 모르는
     * 것이 답을 버릴 이유가 되지 않는다.
     *
     * @param requested 대화가 고른 provider, 모델, effort. null 이면 기본값으로 본다
     */
    public AgentExecution complete(
        AgentExecution execution, Agent agent, RunResult result, ModelChoice requested) {
        return completion.complete(execution, agent, result, requested);
    }


    /**
     * 끝난 실행을 SUCCEEDED 로 갱신하며 답을 같은 저장에서 적는다.
     *
     * <p>다른 에이전트에게 맡긴 실행이 쓴다. 답을 따로 저장하면 그 사이 {@code agent_status} 가 답 없는 SUCCEEDED 를
     * 읽는다. 길이를 자르는 것은 부르는 쪽이 한다.
     *
     * @param outputText 실행 줄의 {@code output_text} 에 적을 답. null 이면 적지 않는다
     */
    public AgentExecution complete(
        AgentExecution execution, Agent agent, RunResult result, ModelChoice requested, String outputText) {
        return completion.complete(execution, agent, result, requested, outputText);
    }


    /** 끝난 실행을 SUCCEEDED 로 갱신하며 {@code together} 가 적는 것을 같은 트랜잭션에 둔다. 트랜잭션 밖에서 부른다. */
    public <T> T completeWith(
        AgentExecution execution, Agent agent, RunResult result, ModelChoice requested, Function<AgentExecution, T> together) {
        return completion.completeWith(execution, agent, result, requested, together);
    }


    /**
     * 이 번호들 중 자식을 가진 것만 낸다.
     *
     * <p>대화 이력이 어느 답에 실행 트리로 가는 길을 붙일지 정하는 데 쓴다. 실행마다 세지 않고 한 번에
     * 읽는다.
     */
    public List<Long> idsHavingChildren(Collection<Long> executionIds) {
        return executions.findParentIdsHavingChildren(executionIds);
    }


    /** 최종 결과를 받지 못한 실행을 FAILED 로 갱신한다. 이미 적힌 사용량은 보존한다. */
    public AgentExecution fail(AgentExecution execution, String errorCode) {
        return completion.fail(execution, errorCode);
    }


    /** 최종 실패 결과의 사용량과 실제 모델을 보존하며 FAILED 와 오류 코드를 함께 남긴다. */
    public AgentExecution fail(
        AgentExecution execution, Agent agent, RunResult result, ModelChoice requested, String errorCode) {
        return completion.fail(execution, agent, result, requested, errorCode);
    }


    /**
     * 최종 실패 결과를 남기고, 멈추기 전까지 받은 답을 같은 저장에서 적는다. 다른 에이전트에게 맡긴 실행이 쓴다. 맡긴 쪽이 그 답을 보고 다시 할지 정한다.
     *
     * @param outputText 실행 줄의 {@code output_text} 에 적을 답. null 이면 적지 않는다
     */
    public AgentExecution fail(
        AgentExecution execution, Agent agent, RunResult result, ModelChoice requested, String errorCode, String outputText) {
        return completion.fail(execution, agent, result, requested, errorCode, outputText);
    }


    /** Hermes 가 돌려준 사용량을 보존하며 실행을 취소로 남긴다. */
    public AgentExecution cancel(AgentExecution execution, Agent agent, RunResult result, ModelChoice requested) {
        return completion.cancel(execution, agent, result, requested);
    }


    /**
     * Hermes 가 돌려준 사용량을 보존하며 실행을 취소로 남기고, 멈춘 자리까지의 답을 같은 저장에서 적는다.
     *
     * <p>다른 에이전트에게 맡긴 실행이 쓴다. 답을 따로 저장하면 그 사이 {@code agent_status} 가 답 없는 CANCELLED 를
     * 읽는다. 길이를 자르는 것은 부르는 쪽이 한다.
     *
     * @param outputText 실행 줄의 {@code output_text} 에 적을 답. null 이면 적지 않는다
     */
    public AgentExecution cancel(
        AgentExecution execution, Agent agent, RunResult result, ModelChoice requested, String outputText) {
        return completion.cancel(execution, agent, result, requested, outputText);
    }


    /**
     * 끝난 결과에 기록할 provider 와 모델을 고른다. Hermes 세션을 조회할 수 있어 실행 줄을 잠그기 전에 부른다. 고른 값은 아래 세 메서드에 넘긴다.
     */
    public SessionRuntime served(AgentExecution execution, Agent agent, RunResult result, ModelChoice requested) {
        return completion.served(execution, agent, result, requested);
    }


    /** {@link #served} 로 먼저 고른 모델로 끝낸다. 실행 줄을 잠근 트랜잭션에서 쓴다. */
    public AgentExecution completeServed(AgentExecution execution, RunResult result, SessionRuntime served, String outputText) {
        return completion.completeServed(execution, result, served, outputText);
    }


    /** {@link #served} 로 먼저 고른 모델로 실패를 남긴다. 실행 줄을 잠근 트랜잭션에서 쓴다. */
    public AgentExecution failServed(
        AgentExecution execution, RunResult result, SessionRuntime served, String errorCode, String outputText) {
        return completion.failServed(execution, result, served, errorCode, outputText);
    }


    /** {@link #served} 로 먼저 고른 모델로 취소를 남긴다. 실행 줄을 잠근 트랜잭션에서 쓴다. */
    public AgentExecution cancelServed(AgentExecution execution, RunResult result, SessionRuntime served, String outputText) {
        return completion.cancelServed(execution, result, served, outputText);
    }


    /** 실행을 취소로 남기며 {@code together} 가 적는 것을 같은 트랜잭션에 둔다. 트랜잭션 밖에서 부른다. */
    public <T> T cancelWith(
        AgentExecution execution, Agent agent, RunResult result, ModelChoice requested, Function<AgentExecution, T> together) {
        return completion.cancelWith(execution, agent, result, requested, together);
    }


    /** 이미 적은 토큰을 보존하며 실행을 취소로 남긴다. */
    public AgentExecution cancel(AgentExecution execution) {
        return completion.cancel(execution);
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
