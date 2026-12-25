package com.bifos.assistant.mcp.tool.memory.application;

import com.bifos.assistant.mcp.application.McpMemoryRemember;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.domain.McpTool;
import com.bifos.assistant.mcp.registry.domain.McpToolBean;
import com.bifos.assistant.mcp.tool.memory.application.dto.MemorySetKindsArguments;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.MemoryKinds;
import lombok.RequiredArgsConstructor;

/**
 * 본문을 받지 않고 커리어 문서의 종류만 바꾸는 MCP 도구다. 계약은 {@code docs/features/memory/career-doc-types/design.md} 의 「종류를 붙이는 도구」 가 갖는다.
 */
@McpToolBean
@RequiredArgsConstructor
public class McpMemoryKindsTool {
    public static final String NAME = "memory_set_kinds";

    private final MemoryCaptureService memoryCaptures;
    private final MemoryService memories;


    @McpTool(name = NAME, order = 300, lead = "Set the career document kinds of a saved memory without changing its text.",
        rules = {McpToolRule.WRITES_MEMORY, McpToolRule.REPORTS_SAVE})
    public McpToolResult set(McpCaller caller, MemorySetKindsArguments arguments) {
        return McpMemoryRemember.kindsResult(memoryCaptures.setKinds(
            caller.user(), caller.memoryAccess(memories::accessOf), arguments.memoryId(), new MemoryKinds(arguments.kinds())));
    }
}
