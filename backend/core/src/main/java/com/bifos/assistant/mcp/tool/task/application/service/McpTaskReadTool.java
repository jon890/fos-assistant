package com.bifos.assistant.mcp.tool.task.application.service;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskRefArguments;
import com.bifos.assistant.mcp.tool.task.application.port.TaskRequests;
import com.bifos.assistant.mcp.tool.task.application.support.TaskToolGuard;
import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 예약 작업 하나를 지시문과 함께 읽는 도구다. */
@Component
@RequiredArgsConstructor
public class McpTaskReadTool implements McpTool<TaskRefArguments> {
    private final TaskRequests requests;
    private final TaskToolGuard guard;


    @Override
    public McpToolName name() {
        return McpToolName.TASK_READ;
    }


    @Override
    public int order() {
        return 311;
    }


    @Override
    public String lead() {
        return "Read one scheduled task of the user with its full instruction.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE);
    }


    @Override
    public Class<TaskRefArguments> arguments() {
        return TaskRefArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, TaskRefArguments arguments) {
        return guard.repeatable(caller, McpToolName.TASK_READ, () -> requests.read(caller.user(), arguments.task()));
    }
}
