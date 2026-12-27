package com.bifos.assistant.mcp.tool.worktree.application.service;

import com.bifos.assistant.mcp.tool.worktree.application.support.WorkTreeCalls;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeListArguments;
import com.bifos.assistant.mcp.tool.worktree.application.port.WorkTreeReads;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import org.springframework.stereotype.Component;

/** 요청자의 작업 보드에서 일을 찾는 도구다. 부를 수 있는 실행은 {@link WorkTreeCalls} 가 정한다. */
@Component
@RequiredArgsConstructor
public class McpWorkTreeListTool implements McpTool<WorkTreeListArguments> {
    private final WorkTreeReads reads;
    private final WorkTreeCalls calls;


    @Override
    public McpToolName name() {
        return McpToolName.WORK_TREE_LIST;
    }


    @Override
    public int order() {
        return 380;
    }


    @Override
    public String lead() {
        return "List or search work items on the user work tree board.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE);
    }


    @Override
    public Class<WorkTreeListArguments> arguments() {
        return WorkTreeListArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, WorkTreeListArguments arguments) {
        return calls.guarded(caller, McpToolName.WORK_TREE_LIST, () -> reads.list(caller.user(), arguments));
    }
}
