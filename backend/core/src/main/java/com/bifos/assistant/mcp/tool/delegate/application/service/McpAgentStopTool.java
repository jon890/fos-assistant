package com.bifos.assistant.mcp.tool.delegate.application.service;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.ToolVariant;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentStopArguments;
import com.bifos.assistant.mcp.tool.delegate.application.dto.StoppedWork;
import com.bifos.assistant.mcp.tool.delegate.application.support.PlannedWorks;
import com.bifos.assistant.mcp.tool.delegate.application.support.SingleDelegations;
import com.bifos.assistant.mcp.tool.delegate.application.support.WorkLookupFailure;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.work.application.dto.WorkOrigin;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 맡긴 일을 멈추는 도구 {@code agent_stop} 이다(docs/features/agent/multi-task-card/design.md 의 「맡기는 도구」).
 *
 * <p>일 번호와 하위 작업 번호로 그만두기는 일을 만드는 실행만 한다. 하위 작업 안의 에이전트가 같은 대화의 다른 일을 그만두지 못하게 한다.
 */
@Component
@RequiredArgsConstructor
public class McpAgentStopTool implements McpTool<AgentStopArguments> {
    private final SingleDelegations singles;
    private final PlannedWorks plans;
    private final WorkDelegations works;
    private final SubtaskScheduler scheduler;
    private final LiveProperties<DelegationProperties> properties;


    @Override
    public McpToolName name() {
        return McpToolName.AGENT_STOP;
    }


    @Override
    public int order() {
        return 34;
    }


    @Override
    public String lead() {
        return "Stop delegated agent work, a subtask, or a single execution.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE);
    }


    @Override
    public Class<AgentStopArguments> arguments() {
        return AgentStopArguments.class;
    }


    /** 계획 카드를 껐으면 {@code work_id} 를 알리지 않는다. */
    @Override
    public ToolVariant variant() {
        return properties.current().planPreview() ? ToolVariant.builder().instructions(List.of(name().wire(), "agent_stop_plan")).build()
            : ToolVariant.builder().schema(AgentStopArguments.SCHEMA_WITHOUT_PLAN).build();
    }


    /** 실행 하나를 멈추거나, 하위 작업과 그 뒤에 이어지는 하위 작업 또는 일 전체를 그만둔다. */
    @Override
    public McpToolResult call(McpCaller caller, AgentStopArguments arguments) {
        if (arguments.workId() != null) {
            if (!properties.current().planPreview()) {
                throw new McpArgumentsRejected();
            }
            return plans.stop(caller, arguments.workId());
        }
        return arguments.executionId() != null ? singles.stop(caller, arguments.executionId()) : stopSubtask(caller, arguments.subtaskId());
    }


    /** 같은 일의 다른 줄은 계속 돈다. */
    private McpToolResult stopSubtask(McpCaller caller, Long subtaskId) {
        AgentExecution origin = caller.originExecution();
        if (works.kindOf(origin) != WorkOrigin.WORK) {
            return WorkLookupFailure.notAllowed();
        }
        return scheduler.stopInConversation(caller.user().id(), origin.conversationId(), subtaskId)
            .map(result -> McpToolResult.json(new StoppedWork(subtaskId, null, result)))
            .orElseGet(WorkLookupFailure::notFound);
    }
}
