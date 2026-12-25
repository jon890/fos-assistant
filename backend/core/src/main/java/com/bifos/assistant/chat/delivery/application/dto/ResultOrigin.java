package com.bifos.assistant.chat.delivery.application.dto;

/**
 * 자동 turn 이 전한 결과가 어디서 시작했고 성공했는지다. 할 일에서 시작한 일의 결과인지 거슬러 찾을 때 쓴다(docs/features/proactive/attention/flow.md).
 *
 * @param executionId 그 일을 맡기거나 승인을 요청한 실행. 모르면 null
 * @param questionMessageId 실행 없이 사용자 메시지가 바로 맡긴 일이면 그 메시지. 아니면 null
 * @param succeeded 결과가 성공인가. 실패, 멈춤, 건너뜀, 알 수 없음은 모두 거짓이다
 */
public record ResultOrigin(Long executionId, Long questionMessageId, boolean succeeded) {
}
