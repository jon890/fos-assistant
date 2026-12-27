package com.bifos.assistant.mcp.tool.task.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/**
 * 지켜보기에 저장한 부탁 하나다.
 *
 * @param text 사용자가 직접 쓴 글. 지워졌거나 읽을 수 없으면 칸이 없다
 * @param deleted 글을 줄 수 없으면 참이고, 줄 수 있으면 칸이 없다
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TaskRequestText(Long id, @Nullable String text, @Nullable Boolean deleted) {

    public static TaskRequestText of(Long id, @Nullable String text) {
        return new TaskRequestText(id, text, text == null ? true : null);
    }
}
