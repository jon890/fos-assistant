package com.bifos.assistant.mcp.tool.followup.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

/**
 * 할 일을 끝냈거나 확인 카드로 사람에게 넘긴 결과다.
 *
 * @param link 끝낸 할 일을 볼 화면. 카드를 띄웠으면 없다
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record FollowUpReply(FollowUpReplyStatus status, String message, @JsonProperty("follow_up") FollowUpItem followUp, @Nullable String link) {
}
