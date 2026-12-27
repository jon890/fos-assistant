package com.bifos.assistant.mcp.tool.delegate.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.ToolVariant;
import com.bifos.assistant.mcp.registry.application.port.VariableTools;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.McpToolMethod;
import com.bifos.assistant.mcp.registry.domain.McpToolBean;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentStatusArguments;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentStopArguments;
import com.bifos.assistant.mcp.tool.delegate.application.dto.DelegateFailure;
import com.bifos.assistant.mcp.tool.delegate.application.dto.StoppedWork;
import com.bifos.assistant.mcp.tool.delegate.application.dto.WorkList;
import com.bifos.assistant.mcp.tool.delegate.application.dto.WorkState;
import com.bifos.assistant.mcp.tool.delegate.application.support.PlannedWorks;
import com.bifos.assistant.mcp.tool.delegate.application.support.SingleDelegations;
import com.bifos.assistant.mcp.tool.delegate.application.support.WorkStates;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.work.application.dto.WorkOrigin;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import lombok.RequiredArgsConstructor;

/**
 * 맡긴 일의 상태를 읽고 멈추는 도구 둘({@code agent_status}, {@code agent_stop})이다(docs/features/agent/multi-task-card/design.md 의 「맡기는 도구」).
 *
 * <p>일 번호와 하위 작업 번호로 읽고 그만두기는 일을 만드는 실행만 한다. 하위 작업 안의 에이전트가 같은 대화의 다른 일을 읽거나 그만두지 못하게 한다.
 */
@McpToolBean
@RequiredArgsConstructor
public class McpDelegateStatusTools implements VariableTools {
    /** {@code agent_status} 가 끝난 줄의 결과를 보이는 앞부분 길이다. 전체 결과는 결과 답이 받는다. */
    private static final int STATUS_RESULT_CHARS = 500;
    private static final String NOT_FOUND = "일이나 하위 작업을 찾을 수 없습니다.";
    private static final String NOT_ALLOWED = "work_id 와 subtask_id 는 대화 답에서 맡긴 일에만 쓴다.";

    private final SingleDelegations singles;
    private final PlannedWorks plans;
    private final WorkStates states;
    private final WorkDelegations works;
    private final WorkViews views;
    private final SubtaskScheduler scheduler;
    private final LiveProperties<DelegationProperties> properties;


    /** 실행 하나, 일 하나, 또는 이 대화에서 마무리하지 않은 일 목록의 상태를 준다. */
    @McpToolMethod(name = McpToolName.AGENT_STATUS, order = 33, lead = "Check the status of delegated work and its agent executions.", rules = McpToolRule.RETRYABLE)
    public McpToolResult status(McpCaller caller, AgentStatusArguments arguments) {
        if (arguments.executionId() != null) {
            return singles.status(caller, arguments.executionId(), arguments.waitFor());
        }
        AgentExecution origin = caller.originExecution();
        if (works.kindOf(origin) != WorkOrigin.WORK) {
            return notAllowed();
        }
        if (arguments.workId() == null) {
            return McpToolResult.json(new WorkList(views.open(caller.user().id(), origin.conversationId()).stream()
                .map(lines -> new WorkState(lines.getFirst().workId(), states.subtasks(lines), null, null)).toList()));
        }
        return views.work(caller.user().id(), origin.conversationId(), arguments.workId(), STATUS_RESULT_CHARS)
            .map(lines -> McpToolResult.json(new WorkState(arguments.workId(), states.subtasks(lines), null, null)))
            .orElseGet(McpDelegateStatusTools::notFound);
    }


    /** 실행 하나를 멈추거나, 하위 작업과 그 뒤에 이어지는 하위 작업 또는 일 전체를 그만둔다. */
    @McpToolMethod(name = McpToolName.AGENT_STOP, order = 34, lead = "Stop delegated agent work, a subtask, or a single execution.", rules = McpToolRule.RETRYABLE)
    public McpToolResult stop(McpCaller caller, AgentStopArguments arguments) {
        if (arguments.workId() != null) {
            if (!properties.current().planPreview()) {
                throw new McpArgumentsRejected();
            }
            return plans.stop(caller, arguments.workId());
        }
        return arguments.executionId() != null ? singles.stop(caller, arguments.executionId()) : stopSubtask(caller, arguments.subtaskId());
    }


    @Override
    public ToolVariant variantOf(McpToolName tool) {
        DelegationProperties current = properties.current();
        if (tool == McpToolName.AGENT_STATUS) {
            return ToolVariant.builder().fills(ToolVariant.fill("statusWaitMax", current.statusWaitMax().toSeconds())).build();
        }
        return current.planPreview() ? ToolVariant.builder().instructions(List.of(tool.wire(), "agent_stop_plan")).build()
            : ToolVariant.builder().schema(AgentStopArguments.SCHEMA_WITHOUT_PLAN).build();
    }


    /** 같은 일의 다른 줄은 계속 돈다. */
    private McpToolResult stopSubtask(McpCaller caller, Long subtaskId) {
        AgentExecution origin = caller.originExecution();
        if (works.kindOf(origin) != WorkOrigin.WORK) {
            return notAllowed();
        }
        return scheduler.stopInConversation(caller.user().id(), origin.conversationId(), subtaskId)
            .map(result -> McpToolResult.json(new StoppedWork(subtaskId, null, result)))
            .orElseGet(McpDelegateStatusTools::notFound);
    }


    private static McpToolResult notAllowed() {
        return McpToolResult.failed(new DelegateFailure("NOT_ALLOWED", NOT_ALLOWED), ToolFailureText.alternative(NOT_ALLOWED, "execution_id 로 묻거나 멈춘다"));
    }


    private static McpToolResult notFound() {
        return McpToolResult.failed(new DelegateFailure("NOT_FOUND", NOT_FOUND),
            ToolFailureText.alternative(NOT_FOUND, "agent_status 를 인자 없이 불러 번호를 다시 읽는다"));
    }
}
