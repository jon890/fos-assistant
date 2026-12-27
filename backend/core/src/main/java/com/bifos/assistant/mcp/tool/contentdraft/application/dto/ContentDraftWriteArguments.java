package com.bifos.assistant.mcp.tool.contentdraft.application.dto;

import com.bifos.assistant.chat.contentdraft.application.service.ContentDraftInputReader;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import com.bifos.assistant.mcp.registry.domain.ToolOneOf;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * 새 원고는 요청 번호를, 고칠 원고는 원고 번호와 지금 판을 함께 준다.
 *
 * @param draft 원고 본문. {@code ContentDraftInputReader} 가 검사한다
 */
@ToolOneOf(groups = {@ToolOneOf.Group("requestId"), @ToolOneOf.Group({"draftId", "expectedRevision"})})
public record ContentDraftWriteArguments(
    @ToolField(pattern = ToolField.LOWER_UUID, nulls = ToolField.Nulls.REJECTED) @Nullable UUID requestId,
    @ToolField(pattern = ToolField.LOWER_UUID, nulls = ToolField.Nulls.REJECTED) @Nullable UUID draftId,
    @ToolField(min = 1, max = ContentDraftInputReader.MAX_REVISION - 1, nulls = ToolField.Nulls.REJECTED) @Nullable Long expectedRevision,
    @ToolField(schema = "content_draft") JsonNode draft) {

    /** 본문을 빼고 낸다. 원고를 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "ContentDraftWriteArguments[body omitted]";
    }
}
