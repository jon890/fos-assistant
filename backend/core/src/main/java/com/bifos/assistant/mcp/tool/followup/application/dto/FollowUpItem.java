package com.bifos.assistant.mcp.tool.followup.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

/**
 * 모델이 받는 할 일 하나다.
 *
 * @param dueAt 서비스 시간대의 기한 글
 * @param startText "지금 하기" 로 보낼 시작 글
 * @param state 고를 목록에서만 준다. 챙기는 할 일이면 {@code open}, 받아들이지 않은 제안이면 {@code proposed} 다
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record FollowUpItem(String id, String title, @JsonProperty("due_at") @Nullable String dueAt, boolean waiting,
    @JsonProperty("start_text") @Nullable String startText, @Nullable String state) {

    /** 제목과 시작 글을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "FollowUpItem[id=" + id + "]";
    }
}
