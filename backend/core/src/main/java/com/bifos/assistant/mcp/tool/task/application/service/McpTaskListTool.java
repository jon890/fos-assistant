package com.bifos.assistant.mcp.tool.task.application.service;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.registry.domain.NoArguments;
import com.bifos.assistant.mcp.tool.task.application.port.TaskRequests;
import com.bifos.assistant.mcp.tool.task.application.support.TaskToolGuard;
import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 요청자의 예약 작업 목록을 읽는 도구다(스펙 service-concepts REQ7). */
@Component
@RequiredArgsConstructor
public class McpTaskListTool implements McpTool<NoArguments> {
    private final TaskRequests requests;
    private final TaskToolGuard guard;


    @Override
    public McpToolName name() {
        return McpToolName.TASK_LIST;
    }


    @Override
    public int order() {
        return 310;
    }


    @Override
    public String lead() {
        return "List the scheduled tasks of the user.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE);
    }


    @Override
    public Class<NoArguments> arguments() {
        return NoArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, NoArguments arguments) {
        return guard.repeatable(caller, McpToolName.TASK_LIST, () -> requests.list(caller.user()));
    }
}
