package com.bifos.assistant.chat.turn.application.dto;

/** 성공한 답을 저장한 트랜잭션 안에서만 알린다. 취소한 답의 조각은 제외한다. */
public record AnswerSaved(Long executionId, Long userId, Long conversationId) {
}
