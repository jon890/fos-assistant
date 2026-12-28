package com.bifos.assistant.mcp.tool.memory.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;

/**
 * {@code memory_undo} 의 인자다.
 *
 * @param memoryId 합쳐 만든 문서나 지운 기억의 번호
 */
public record MemoryUndoArguments(@ToolField(name = "memory_id") long memoryId) {
}
