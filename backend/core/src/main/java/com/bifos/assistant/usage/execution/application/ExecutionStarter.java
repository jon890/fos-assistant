package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.application.dto.ExecutionAdmission;
import com.bifos.assistant.usage.execution.application.dto.ExecutionContextSnapshot;
import com.bifos.assistant.usage.execution.application.dto.ExecutionStart;
import com.bifos.assistant.usage.execution.application.port.SubtaskSlots;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import java.time.Clock;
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


    /** 부모가 있으면 부모의 하위 작업을 물려받는다. 부모의 하위 작업을 읽는 것부터 줄을 만드는 것까지 한 잠금 안에서 한다. */
    public AgentExecution start(ExecutionStart start) {
        if (start.parentExecutionId() == null) {
            return record(start);
        }
        return limiter.underUserLock(
            start.user().id(), () -> record(start.inSubtask(subtaskExecutions.findSubtaskId(start.parentExecutionId()))));
    }


    /** 로그인 판단은 원래 실행의 트리로 도구 권한을 정한다. 하위 작업의 실행 수와 결과 조회에는 판단 줄을 넣지 않는다. */
    public AgentExecution startJudgment(
        CurrentUser user, Agent agent, ModelChoice requested, ModelTier tier, String session, ExecutionAdmission admission, AgentExecution origin,
        QuotaScope quotaScope) {
        return limiter.underUserLock(user.id(), () -> record(ExecutionStart.judgment(
            user, agent, requested, tier, session, admission, origin, origin.startedFromUnattendedWork(executions::findById), quotaScope)));
    }


    private AgentExecution record(ExecutionStart start) {
        Long userId = start.user().id();
        ExecutionAdmission admission = start.admission() != null ? start.admission() : admissionOf(start);
        AgentExecution execution = limiter.admit(
            userId,
            admission,
            () -> subtaskSlots.full(userId, start.subtaskId()),
            () -> inSubtask(start.subtaskId(), executions.save(row(start))));
        contextSources.write(execution.id(), start.context().sources());
        return execution;
    }


    /**
     * 부모가 있으면 자식, 대화만 있으면 대화 turn 의 루트, 둘 다 없으면 백그라운드 실행이다. 부모 없이 위임 키가 있는 실행(스킬 맡기기, 비서 중심
     * 대화 스펙 REQ10)은 turn 자리를 쥐지 않으므로 자식처럼 사용자 한도로 센다(ADR-069). 부모가 하위 작업에 딸렸으면 하위 작업 안의
     * 위임이다(docs/features/agent/multi-task-card/design.md 의 「차례 정하기」).
     */
    private ExecutionAdmission admissionOf(ExecutionStart start) {
        if (start.parentExecutionId() == null && start.conversation() != null && start.delegationKey() != null) {
            return ExecutionAdmission.CHILD;
        }
        if (start.subtaskId() != null) {
            return ExecutionAdmission.SUBTASK_DESCENDANT;
        }
        if (start.parentExecutionId() != null) {
            return inBackgroundConversation(start) ? ExecutionAdmission.BACKGROUND_CHILD : ExecutionAdmission.CHILD;
        }
        return start.conversation() != null ? ExecutionAdmission.TURN_ROOT : ExecutionAdmission.BACKGROUND;
    }


    /** 트리의 루트가 매일 깨우기의 대화에서 도는가. */
    private boolean inBackgroundConversation(ExecutionStart start) {
        Long rootId = start.rootExecutionId() == null ? start.parentExecutionId() : start.rootExecutionId();
        return limiter.isBackgroundConversation(executions.findById(rootId).map(AgentExecution::conversationId).orElse(null));
    }


    /** 하위 작업 안에서 맡긴 실행이면 부모의 하위 작업을 같은 잠금 안에서 적는다. 그래야 다음 판정이 이 줄을 4자리에 센다. */
    private AgentExecution inSubtask(Long subtaskId, AgentExecution saved) {
        if (subtaskId != null) {
            transactions.executeWithoutResult(status -> subtaskExecutions.assign(saved.id(), subtaskId));
        }
        return saved;
    }


    private AgentExecution row(ExecutionStart start) {
        Agent agent = start.agent();
        ModelChoice requested = start.requested();
        ExecutionContextSnapshot context = start.context();
        return AgentExecution.builder()
            .userId(start.user().id())
            .conversationId(start.conversation() == null ? null : start.conversation().id())
            .agentId(agent.id())
            .profileName(agent.runtimeTarget().unit())
            .runtime(agent.runtimeTarget().kind())
            .costMode(agent.costMode())
            .startedAt(clock.instant())
            .hermesSessionId(start.hermesSessionId())
            .delegationKey(start.delegationKey() == null ? null : start.delegationKey().value())
            .parentExecutionId(start.parentExecutionId())
            .rootExecutionId(start.rootExecutionId())
            .retryOfExecutionId(start.retryOfExecutionId())
            .provider(requested == null ? null : requested.provider())
            .model(requested == null ? null : requested.model())
            .reasoningEffort(requested == null ? null : requested.reasoningEffort())
            .reasoningEffortSource(start.effortSource())
            .modelTier(start.modelTier() == null ? null : start.modelTier().name())
            .requestReceivedAt(start.requestReceivedAt())
            .contextChars(context.contextChars())
            .contextOmittedItems(context.contextOmittedItems())
            .runtimeFingerprint(context.runtimeFingerprint())
            .instructionsHash(context.instructionsHash())
            .fromUnattendedWork(context.fromUnattendedWork())
            .viewOnly(context.viewOnly())
            .quotaScope(quotaScopeOf(start))
            .browserWorkKey(browserWorkOf(start))
            .status(ExecutionStatus.RUNNING)
            .build();
    }


    /**
     * 앞 일의 브라우저를 이어 쓰면 그 일의 열쇠다. 카드 뒤에 이어 가는 답은 카드를 띄운 실행의 일을 잇고, 맡긴 실행은 부모가 이어받은 열쇠를 그대로 받는다. 하위 작업의
     * 실행을 잇는 답은 비워 둔다. 대화의 답이 하위 작업의 열쇠를 쓰면 차례 줄이 끝난 하위 작업으로 보고 자리를 놓는다.
     */
    private String browserWorkOf(ExecutionStart start) {
        Long browserFrom = start.context().browserFrom();
        if (browserFrom != null) {
            return executions.findById(browserFrom).filter(from -> from.subtaskId() == null).map(AgentExecution::browserWork).orElse(null);
        }
        return start.parentExecutionId() == null ? null
            : executions.findById(start.parentExecutionId()).map(AgentExecution::browserWorkKey).orElse(null);
    }


    /** 부모가 평가면 맡긴 실행과 판단 실행도 평가다. 그 밖에는 이 실행이 쓰는 계정이다. */
    private QuotaScope quotaScopeOf(ExecutionStart start) {
        QuotaScope parent = start.parentExecutionId() == null ? null
            : executions.findById(start.parentExecutionId()).map(AgentExecution::quotaScope).orElse(null);
        return QuotaScope.following(parent, start.context().quotaScope());
    }
}
