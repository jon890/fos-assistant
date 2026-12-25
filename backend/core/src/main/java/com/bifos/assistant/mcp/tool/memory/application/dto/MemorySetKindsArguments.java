package com.bifos.assistant.mcp.tool.memory.application.dto;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import com.bifos.assistant.mcp.tool.memory.domain.MemoryKindArguments;
import com.bifos.assistant.memory.domain.type.MemoryKind;
import java.util.List;
import java.util.Set;

/**
 * {@code memory_set_kinds} 의 인자다.
 *
 * @param memoryId 종류를 바꿀 기억이나 문서의 번호
 * @param kinds 남길 종류 전부. 비면 모두 뗀다
 */
public record MemorySetKindsArguments(
    @ToolField(name = "memory_id") long memoryId,
    @ToolField(value = MemoryKindArguments.DESCRIPTION, maxItems = MemoryKindArguments.MAX) List<MemoryKind> kinds) {

    /** @throws McpArgumentsRejected 같은 종류를 두 번 적었을 때. 하나라도 틀리면 나머지만 바꾸지 않는다 */
    public MemorySetKindsArguments {
        if (Set.copyOf(kinds).size() != kinds.size()) {
            throw new McpArgumentsRejected();
        }
    }
}
