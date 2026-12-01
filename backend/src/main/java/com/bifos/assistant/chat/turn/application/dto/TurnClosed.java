package com.bifos.assistant.chat.turn.application.dto;

/**
 * turn 하나가 닫혔다. {@code stopped} 는 그 turn 이 중지로 끝났다는 뜻이다. {@code executionId} 는 그 turn 의 실행 번호이고 실행이 붙기 전에
 * 닫혔으면 null 이다.
 */
public record TurnClosed(Long conversationId, boolean stopped, Long executionId) {
}
