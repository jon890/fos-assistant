package com.bifos.assistant.mcp.tool.delegate.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.chat.attachment.application.dto.SentTextHandover;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.purchase.application.PurchaseReachNotices;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.ToolVariant;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentDelegateStepsArguments;
import com.bifos.assistant.mcp.tool.delegate.application.dto.PlanRequest;
import com.bifos.assistant.mcp.tool.delegate.application.dto.StepsRequest;
import com.bifos.assistant.mcp.tool.delegate.application.dto.WorkState;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStep;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.work.application.DelegationWaiter;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.work.application.dto.WorkOrigin;
import com.bifos.assistant.orchestration.work.application.dto.WorkWait;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import org.springframework.stereotype.Component;

/** 사용자의 일 하나를 하위 작업으로 나눠 맡기는 도구다(docs/features/agent/multi-task-card/design.md 의 「맡기는 도구」). */
@Component
@RequiredArgsConstructor
public class McpAgentDelegateStepsTool implements McpTool<AgentDelegateStepsArguments> {
    /** 계획 카드를 켰을 때의 영어 요지다. 매 실행 목록에는 이 문장만 들어간다. */
    private static final String PLAN_LEAD = "Delegate a task split into steps, shown on a work card and started right away.";

    private final PlannedWorks plans;
    private final WorkStates states;
    private final WorkDelegations works;
    private final DelegationWaiter waiter;
    private final PurchaseReachNotices reachNotices;
    private final DelegateCalls calls;
    private final LiveProperties<DelegationProperties> properties;


    @Override
    public McpToolName name() {
        return McpToolName.AGENT_DELEGATE_STEPS;
    }


    @Override
    public int order() {
        return 32;
    }


    @Override
    public String lead() {
        return "Delegate one user task split into steps to other agents at once.";
    }


    @Override
    public Class<AgentDelegateStepsArguments> arguments() {
        return AgentDelegateStepsArguments.class;
    }


    /** 계획 카드를 켜면 {@code preview} 로 계획도 받아 요지와 스키마까지 달라진다. */
    @Override
    public ToolVariant variant() {
        DelegationProperties current = properties.current();
        long waitSeconds = current.delegateWaitMax().toSeconds();
        String waits = waitSeconds > 0 ? "agent_delegate_steps_wait" : "agent_delegate_steps_nowait";
        var variant = ToolVariant.builder().fills(ToolVariant.fill("waitSeconds", waitSeconds));
        return current.planPreview()
            ? variant.instructions(List.of(name().wire(), DelegateCalls.TIER, waits, "agent_delegate_steps_plan")).lead(PLAN_LEAD).schema(AgentDelegateStepsArguments.SCHEMA_WITH_PLAN).build()
            : variant.instructions(List.of(name().wire(), DelegateCalls.TIER, waits)).build();
    }


    /** 일 하나를 하위 작업으로 나눠 맡기거나, {@code work_id} 의 일에 더하거나 고친다. 일을 만드는 실행만 받는다. */
    @Override
    public McpToolResult call(McpCaller caller, AgentDelegateStepsArguments arguments) {
        if (arguments.plan()) {
            if (!properties.current().planPreview()) {
                throw new McpArgumentsRejected();
            }
            return plans.save(caller, PlanRequest.of(arguments), DelegateCalls.workKey(DelegateCalls.keyOf(caller)));
        }
        return delegateSteps(caller, StepsRequest.of(arguments));
    }


    private McpToolResult delegateSteps(McpCaller caller, StepsRequest request) {
        AgentExecution origin = caller.originExecution();
        boolean makesWork = works.kindOf(origin) == WorkOrigin.WORK;
        Map<String, String> handovers = new HashMap<>();
        if (request.withUserMessage() && makesWork) {
            for (String agentCode : request.steps().stream().map(WorkStep::agentCode).distinct().toList()) {
                SentTextHandover handover = calls.handOver(caller, agentCode);
                if (!handover.accepted()) {
                    return DelegateCalls.handoverFailure(handover);
                }
                handovers.put(agentCode, handover.prefix());
            }
        }
        List<String> sites = makesWork
            ? request.steps().stream().filter(step -> step.purchaseScope() == PurchaseScope.BUY).flatMap(step -> step.purchaseSites().stream()).toList() : List.of();
        // 기다리는 동안 하위 작업이 같은 사이트의 후보를 올릴 수 있어, 하위 작업을 만들기 전에 알릴 사이트를 정한다
        var notice = reachNotices.claim(origin, sites);
        WorkCreated created = reachNotices.keepIfAccepted(notice,
            () -> works.create(caller.user(), origin, DelegateCalls.workKey(DelegateCalls.keyOf(caller)), request.steps(), request.workId(), request.title(), handovers));
        if (!created.accepted()) {
            return DelegateCalls.refusal(created);
        }
        return reachNotices.keepUnlessFailed(notice, () -> {
            WorkWait waited = waiter.awaitWork(origin, created.workId());
            return McpToolResult.json(new WorkState(created.workId(), states.subtasks(waited.lines()), notice.body(),
                states.note(created.workId(), waited, waited.lines()).orElse(null)));
        });
    }
}
