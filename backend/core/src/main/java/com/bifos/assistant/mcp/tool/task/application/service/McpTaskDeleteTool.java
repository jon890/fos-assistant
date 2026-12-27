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

/** 예약 작업을 승인 카드 없이 바로 지우는 도구다(ADR-20261203 / money-only-approval). */
@Component
@RequiredArgsConstructor
public class McpTaskDeleteTool implements McpTool<TaskRefArguments> {
    private final TaskRequests requests;
    private final TaskToolGuard guard;


    @Override
    public McpToolName name() {
        return McpToolName.TASK_DELETE;
    }


    @Override
    public int order() {
        return 315;
    }


    @Override
    public String lead() {
        return "Delete a scheduled task the user asked to remove.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.NOT_IN_CHECK, McpToolRule.ATTENDED_ONLY);
    }


    @Override
    public Class<TaskRefArguments> arguments() {
        return TaskRefArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, TaskRefArguments arguments) {
        return guard.once(caller, () -> requests.delete(caller.user(), arguments.task()));
    }
}
