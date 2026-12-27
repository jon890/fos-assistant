package com.bifos.assistant.mcp.tool.task.application.service;

import com.bifos.assistant.mcp.application.McpCallerResolver;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskStateArguments;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskSwitch;
import com.bifos.assistant.mcp.tool.task.application.port.TaskRequests;
import com.bifos.assistant.mcp.tool.task.application.support.TaskToolGuard;
import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 예약 작업을 멈추거나 다시 켜는 도구다(스펙 service-concepts REQ10). */
@Component
@RequiredArgsConstructor
public class McpTaskStateTool implements McpTool<TaskStateArguments> {
    private final TaskRequests requests;
    private final TaskToolGuard guard;
    private final McpCallerResolver callers;


    @Override
    public McpToolName name() {
        return McpToolName.TASK_SET_STATE;
    }


    @Override
    public int order() {
        return 314;
    }


    @Override
    public String lead() {
        return "Pause or resume a scheduled task by setting its state.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE, McpToolRule.OPENS_NEW_RUN);
    }


    @Override
    public Class<TaskStateArguments> arguments() {
        return TaskStateArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, TaskStateArguments arguments) {
        boolean unattended = callers.unattended(caller);
        return guard.repeatable(caller, McpToolName.TASK_SET_STATE,
            () -> requests.setPaused(caller.user(), arguments.task(), arguments.state() == TaskSwitch.PAUSED, unattended));
    }
}
