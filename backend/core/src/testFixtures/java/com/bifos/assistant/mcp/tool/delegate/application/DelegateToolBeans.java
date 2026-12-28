package com.bifos.assistant.mcp.tool.delegate.application;

import com.bifos.assistant.agent.application.AgentCapabilitiesReader;
import com.bifos.assistant.agent.application.port.AgentConnectorBindings;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.attachment.application.SentTextAttachments;
import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.mcp.purchase.application.PurchaseReachNotices;
import com.bifos.assistant.mcp.tool.delegate.application.port.WaitingAskReplies;
import com.bifos.assistant.mcp.tool.delegate.application.port.WaitingCards;
import com.bifos.assistant.mcp.tool.delegate.application.support.DelegationCalls;
import com.bifos.assistant.mcp.tool.delegate.application.support.PlannedWorks;
import com.bifos.assistant.mcp.tool.delegate.application.support.SingleDelegations;
import com.bifos.assistant.mcp.tool.delegate.application.support.WorkStates;
import com.bifos.assistant.mcp.tool.delegate.application.service.McpAgentDelegateStepsTool;
import com.bifos.assistant.mcp.tool.delegate.application.service.McpAgentDelegateTool;
import com.bifos.assistant.mcp.tool.delegate.application.service.McpAgentListTool;
import com.bifos.assistant.mcp.tool.delegate.application.service.McpAgentStatusTool;
import com.bifos.assistant.mcp.tool.delegate.application.service.McpAgentStopTool;
import com.bifos.assistant.mcp.tool.delegate.application.service.McpAskAnswerTool;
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
    WorkPlanDrafts drafts, WorkPlanStarts starts, WaitingAskReplies replies, WaitingCards cards,
    BrowserTurnRequests browserTurns, LiveProperties<DelegationProperties> properties, Clock clock) {

    public McpAgentDelegateTool delegate() {
        return new McpAgentDelegateTool(singles(), states(), works, waiter, new DelegationCalls(sentTexts), properties);
    }


    public McpAgentDelegateStepsTool delegateSteps() {
        return new McpAgentDelegateStepsTool(plans(), states(), works, waiter, new DelegationCalls(sentTexts), notices, properties);
    }


    public McpAgentStatusTool status() {
        return new McpAgentStatusTool(singles(), states(), works, views, cards, browserTurns, properties);
    }


    public McpAgentStopTool stop() {
        return new McpAgentStopTool(singles(), plans(), works, scheduler, properties);
    }


    public Object[] all() {
        return new Object[] {new McpAgentListTool(delegations, capabilities), delegate(), delegateSteps(), status(), stop(), new McpAskAnswerTool(works, replies)};
    }


    private SingleDelegations singles() {
        return new SingleDelegations(delegations, waiter, scheduler, deliveries, outputs, progress, agents, bindings, asks, membership, clock,
            InstructionTestSupport.sets());
    }


    private PlannedWorks plans() {
        return new PlannedWorks(drafts, starts, works, scheduler, notices, states());
    }


    private WorkStates states() {
        return new WorkStates(views, waits, properties, clock, InstructionTestSupport.sets());
    }
}
