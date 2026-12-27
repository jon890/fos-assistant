package com.bifos.assistant.mcp.tool.contentdraft.application.dto;

import com.bifos.assistant.chat.contentdraft.application.service.ContentDraftInputReader;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** @param revision 없으면 현재 판을 읽는다 */
public record ContentDraftReadArguments(
    @ToolField(pattern = ToolField.LOWER_UUID) UUID draftId,
    @ToolField(min = 1, max = ContentDraftInputReader.MAX_REVISION, nulls = ToolField.Nulls.REJECTED) @Nullable Long revision) {
}
