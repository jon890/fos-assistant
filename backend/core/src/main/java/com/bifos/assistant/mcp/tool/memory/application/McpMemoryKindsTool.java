package com.bifos.assistant.mcp.tool.memory.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.memory.application.dto.MemorySetKindsArguments;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.MemoryKinds;
import lombok.RequiredArgsConstructor;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 본문을 받지 않고 커리어 문서의 종류만 바꾸는 MCP 도구다. 계약은 {@code docs/features/memory/career-doc-types/design.md} 의 「종류를 붙이는 도구」 가 갖는다.
 */
@Component
@RequiredArgsConstructor
public class McpMemoryKindsTool implements McpTool<MemorySetKindsArguments> {
    private final MemoryCaptureService memoryCaptures;
    private final MemoryService memories;


    @Override
    public McpToolName name() {
        return McpToolName.MEMORY_SET_KINDS;
    }


    @Override
    public int order() {
        return 300;
    }


    @Override
    public String lead() {
        return "Set the career document kinds of a saved memory without changing its text.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.WRITES_MEMORY, McpToolRule.REPORTS_SAVE);
    }


    @Override
    public Class<MemorySetKindsArguments> arguments() {
        return MemorySetKindsArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, MemorySetKindsArguments arguments) {
        return McpMemoryRemember.kindsResult(memoryCaptures.setKinds(
            caller.user(), caller.memoryAccess(memories::accessOf), arguments.memoryId(), new MemoryKinds(arguments.kinds())));
    }
}
