package com.bifos.assistant.mcp.tool.worktree.application.service;

import com.bifos.assistant.mcp.tool.worktree.application.support.WorkTreeCalls;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeReadArguments;
import com.bifos.assistant.mcp.tool.worktree.application.port.WorkTreeReads;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import org.springframework.stereotype.Component;

/** 요청자의 작업 보드에서 일 하나를 읽는 도구다. 부를 수 있는 실행은 {@link WorkTreeCalls} 가 정한다. */
@Component
@RequiredArgsConstructor
public class McpWorkTreeReadTool implements McpTool<WorkTreeReadArguments> {
    private final WorkTreeReads reads;
    private final WorkTreeCalls calls;


    @Override
    public McpToolName name() {
        return McpToolName.WORK_TREE_READ;
    }


    @Override
    public int order() {
        return 390;
    }


    @Override
    public String lead() {
        return "Read one work tree item with its steps, results, and linked notes.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE);
    }


    @Override
    public Class<WorkTreeReadArguments> arguments() {
        return WorkTreeReadArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, WorkTreeReadArguments arguments) {
        return calls.guarded(caller, McpToolName.WORK_TREE_READ, () -> reads.read(caller.user(), arguments));
    }
}
