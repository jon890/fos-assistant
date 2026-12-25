package com.bifos.assistant.connector.plan.application.dto;

import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/**
 * 계획이 닫혔거나 바뀌어 일을 시작하지 못했다는 답이다.
 *
 * @param code 오류 코드 이름
 * @param card 지금 보일 카드. 없으면 칸을 넣지 않는다
 */
@JsonPropertyOrder({"code", "message", "card"})
public record StartWorkRefused(String code, String message, @JsonInclude(JsonInclude.Include.NON_NULL) TaskCardView card) {
}
