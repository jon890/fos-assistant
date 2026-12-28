package com.bifos.assistant.mcp.tool.file.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;
import org.jspecify.annotations.Nullable;

/**
 * {@code file_space_send} 의 인자다. 받는 주소와 글은 받지 않는다.
 *
 * @param link 「내 파일」 링크나 그 번호. 꼴이 아니면 인자 오류가 아니라 도구가 {@code INVALID_LINK} 로 답한다
 * @param connectorId 보낼 연결이 여럿일 때 고른 연결
 */
public record FileSpaceSendArguments(
    @ToolField(minLength = 1, asGiven = true) String link,
    @ToolField(name = "connector_id", minLength = 1, maxLength = 80) @Nullable String connectorId) {
}
