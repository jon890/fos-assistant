package com.bifos.assistant.mcp.tool.task.application.service;

import com.bifos.assistant.mcp.application.McpCallerResolver;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.ToolVariant;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.tool.followup.application.FollowUpRights;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskToolInput;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskUpdateArguments;
import com.bifos.assistant.mcp.tool.task.application.port.TaskRequests;
import com.bifos.assistant.mcp.tool.task.application.support.TaskToolGuard;
import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 예약 작업에서 받은 칸만 바로 고치는 도구다(스펙 service-concepts REQ9). */
@Component
@RequiredArgsConstructor
public class McpTaskUpdateTool implements McpTool<TaskUpdateArguments> {
    private final TaskRequests requests;
    private final TaskToolGuard guard;
    private final FollowUpRights rights;
    private final McpCallerResolver callers;


    @Override
    public McpToolName name() {
        return McpToolName.TASK_UPDATE;
    }


    @Override
    public int order() {
        return 313;
    }


    @Override
    public String lead() {
        return "Update the title, instruction, schedule, or notify setting of a scheduled task.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.OPENS_NEW_RUN);
    }


    @Override
    public Class<TaskUpdateArguments> arguments() {
        return TaskUpdateArguments.class;
    }


    @Override
    public ToolVariant variant() {
        return ToolVariant.builder().instructions(List.of("task_update", "task_write_rules", "task_update_end"))
            .fills(ToolVariant.fill("startTextMax", TaskToolInput.START_TEXT_MAX)).build();
    }


    @Override
    public McpToolResult call(McpCaller caller, TaskUpdateArguments arguments) {
        boolean unattended = callers.unattended(caller);
        return guard.withStartText(caller, arguments.startText(), () -> requests.update(caller.user(), caller.originExecution().id(), arguments.task(),
            arguments.changes(), unattended, rights.instructedByPerson(caller)));
    }
}
