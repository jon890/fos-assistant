package com.bifos.assistant.mcp.tool.delegate.application;

import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.agent.application.AgentCapabilitiesReader;
import com.bifos.assistant.agent.application.port.AgentConnectorBindings;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.attachment.application.SentTextAttachments;
import com.bifos.assistant.mcp.purchase.application.PurchaseReachNotices;
import com.bifos.assistant.mcp.tool.delegate.application.port.WaitingAskReplies;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.application.WorkMembership;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import com.bifos.assistant.orchestration.work.application.DelegationWaiter;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.work.application.WorkPlanDrafts;
import com.bifos.assistant.orchestration.work.application.WorkPlanStarts;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.application.ExecutionDeliveryWriter;
import com.bifos.assistant.usage.execution.application.ExecutionOutputs;
import com.bifos.assistant.usage.execution.application.ExecutionProgress;
import java.time.Clock;
import lombok.Builder;

/** 가짜 서비스로 맡기기 도구를 실제처럼 묶는다. 쓰지 않는 서비스는 비워 둔다. */
@Builder
public record DelegateToolBeans(AgentDelegationService delegations, AgentCapabilitiesReader capabilities, SentTextAttachments sentTexts, DelegationWaiter waiter,
    ExecutionDeliveryWriter deliveries, ExecutionOutputs outputs, AgentRepository agents, AgentConnectorBindings bindings, ExecutionProgress progress,
    WorkDelegations works, WorkViews views, SubtaskScheduler scheduler, DelegatedAsks asks, WorkMembership membership, SubtaskWaits waits, PurchaseReachNotices notices,
    WorkPlanDrafts drafts, WorkPlanStarts starts, WaitingAskReplies replies, LiveProperties<DelegationProperties> properties, Clock clock) {

    public McpAgentDelegateTool delegate() {
        return new McpAgentDelegateTool(singles(), states(), works, waiter, new DelegateCalls(sentTexts), properties);
    }


    public McpAgentDelegateStepsTool delegateSteps() {
        return new McpAgentDelegateStepsTool(plans(), states(), works, waiter, notices, new DelegateCalls(sentTexts), properties);
    }


    public McpTool<?>[] all() {
        return new McpTool<?>[] {new McpAgentListTool(delegations, capabilities), delegate(), delegateSteps(),
            new McpAgentStatusTool(singles(), states(), works, views, properties), new McpAgentStopTool(singles(), plans(), works, scheduler, properties),
            new McpAskAnswerTool(works, replies)};
    }


    private SingleDelegations singles() {
        return new SingleDelegations(delegations, waiter, deliveries, outputs, progress, agents, bindings, asks, membership, clock);
    }


    private PlannedWorks plans() {
        return new PlannedWorks(drafts, starts, works, scheduler, notices);
    }


    private WorkStates states() {
        return new WorkStates(views, waits, properties, clock);
    }
}
