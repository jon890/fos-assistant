package com.bifos.assistant.mcp.tool.file.application.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

/**
 * {@code file_space_read} 결과의 첫 줄이다. 파일 글은 이 줄 뒤에 감싸지 않고 붙는다.
 *
 * @param nextOffset 이어 읽을 자리. 끝까지 읽었으면 null 이고 그대로 준다
 */
public record FileSpacePage(String title, @Nullable String description, String link, String format, int offset, int returned, int total,
    @JsonProperty("next_offset") @Nullable Integer nextOffset, String message) {
}
