package com.bifos.assistant.mcp.tool.file.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;
import org.jspecify.annotations.Nullable;

/**
 * {@code file_space_read} 의 인자다.
 *
 * @param link 링크 꼴이 아니면 인자 오류가 아니라 도구가 {@code INVALID_LINK} 로 답한다
 * @param offset 읽기 시작할 글자 자리(코드 포인트). null 이면 처음부터다
 */
public record FileSpaceReadArguments(
    @ToolField(minLength = 1, asGiven = true) String link,
    @ToolField(min = 0) @Nullable Integer offset) {
}
