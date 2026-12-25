package com.bifos.assistant.mcp.tool.knowledge.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;
import org.jspecify.annotations.Nullable;

/**
 * {@code knowledge_archive} 의 인자다.
 *
 * @param proposeOnly 받고 버리는 옛 인자다. 까닭은 {@link KnowledgeWriteArguments} 와 같다
 */
public record KnowledgeArchiveArguments(
    @ToolField(name = "memory_id") long memoryId,
    @ToolField(name = "propose_only", hidden = true, nulls = ToolField.Nulls.REJECTED) @Nullable Boolean proposeOnly) {
}
