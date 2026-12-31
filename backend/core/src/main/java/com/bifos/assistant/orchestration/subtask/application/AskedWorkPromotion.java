package com.bifos.assistant.orchestration.subtask.application;

import com.bifos.assistant.orchestration.delegation.application.DelegationRuns;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.attachment.application.dto.SentTextHandover;
import com.bifos.assistant.orchestration.subtask.application.dto.AskOutcome;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStepOrder;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 일이 없던 위임을 질문 저장과 같은 사용자 잠금, 같은 트랜잭션에서 일로 올린다. */
@Component
@RequiredArgsConstructor
class AskedWorkPromotion {

    private final ProactiveCheckGuard checks;
    private final AgentExecutionRepository executions;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final DelegatedSubtaskRepository subtasks;
    private final AgentService agents;
    private final SubtaskTexts texts;


    AskOutcome open(AgentExecution execution, DelegationRuns runs, BooleanSupplier openAsk) {
        var check = checks.checkOf(execution);
        if (check.isPresent() && check.get().trigger() != CheckTrigger.BRIEFING) {
            return AskOutcome.NOT_IN_WORK;
        }
        if (check.isPresent() && check.get().status() != CheckStatus.RUNNING) {
            return AskOutcome.STOPPING;
        }
        List<AgentExecution> tree = new ArrayList<>(executions.findByRootExecutionId(execution.treeRootId()));
        executions.findById(execution.treeRootId()).ifPresent(tree::add);
        AgentExecution top = outermostDelegation(execution, tree);
        if (top.status() == ExecutionStatus.CANCELLED || top.status() == ExecutionStatus.FAILED || runs.stopping(top)) {
            return AskOutcome.STOPPING;
        }
        if (top.conversationId() == null || top.hermesSessionId() == null) {
            return AskOutcome.NOT_IN_WORK;
        }
        var input = runs.promotionInputOf(top.id());
        if (!openAsk.getAsBoolean()) {
            return AskOutcome.ALREADY_ASKED;
        }
        String task = input.task();
        String name = agents.findById(top.agentId()).map(Agent::name).orElse("맡은 에이전트");
        if (!task.isBlank()) {
            name = WorkViews.clip(name + " · " + SentTextHandover.withoutNotice(task).lines().findFirst().orElse(""), WorkStepOrder.NAME_MAX_CHARS);
        }
        QuotaScope evaluation = top.quotaScope() == QuotaScope.EVALUATION ? QuotaScope.EVALUATION : null;
        DelegatedSubtask row = subtasks.save(DelegatedSubtask.promoted(top.userId(), top.conversationId(), top.agentId(),
            top.id(), name, task, top.hermesSessionId(), top.startedAt()).onAccount(evaluation, null).onTier(input.tier()).withGuidance(input.guidance()));
        row.joinWork(row.id());
        texts.seal(row);
        List<Long> ids = DelegationRuns.idsUnder(top.id(), tree).stream().sorted().toList();
        subtaskExecutions.assignAll(ids, row.id());
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                runs.detachFromTurn(top, tree);
            }
        });
        return AskOutcome.OPENED;
    }


    private static AgentExecution outermostDelegation(AgentExecution execution, List<AgentExecution> tree) {
        Map<Long, AgentExecution> byId = tree.stream().collect(Collectors.toMap(AgentExecution::id, row -> row));
        AgentExecution top = execution;
        while (top.parentExecutionId() != null) {
            AgentExecution parent = byId.get(top.parentExecutionId());
            if (parent == null || parent.delegationKey() == null) {
                break;
            }
            top = parent;
        }
        return top;
    }
}
