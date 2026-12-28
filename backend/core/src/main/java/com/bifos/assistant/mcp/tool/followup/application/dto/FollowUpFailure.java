package com.bifos.assistant.mcp.tool.followup.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * 할 일을 바꾸지 않은 결과다.
 *
 * @param candidates 모델이 보고 고를 할 일. 없으면 칸을 내지 않는다
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record FollowUpFailure(FollowUpReplyStatus status, String message, List<FollowUpItem> candidates) {
}
