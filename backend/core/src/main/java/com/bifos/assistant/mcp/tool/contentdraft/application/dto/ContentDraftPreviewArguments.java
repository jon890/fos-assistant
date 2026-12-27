package com.bifos.assistant.mcp.tool.contentdraft.application.dto;

import com.bifos.assistant.chat.contentdraft.application.service.ContentDraftInputReader;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * 원고 번호와 판, 선택 바인딩 번호만 받는다. 소유자, profile, 경로는 받지 않는다.
 *
 * @param bindingId 없으면 요청자 에이전트의 snapshot 지원 바인딩이 정확히 하나일 때만 그것을 쓴다
 */
public record ContentDraftPreviewArguments(
    @ToolField(pattern = ToolField.LOWER_UUID) UUID draftId,
    @ToolField(min = 1, max = ContentDraftInputReader.MAX_REVISION) long revision,
    @ToolField(min = 1, nulls = ToolField.Nulls.REJECTED) @Nullable Long bindingId) {
}
