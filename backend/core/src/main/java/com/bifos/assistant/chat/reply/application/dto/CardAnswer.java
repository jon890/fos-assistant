package com.bifos.assistant.chat.reply.application.dto;

/**
 * 도는 turn 이 받은 질문 카드의 답이다. 질문을 저장하기 전에도 같은 카드의 다른 답이 이 답을 보게 한다.
 *
 * @param executionId 카드를 띄운 실행
 * @param text 답 글
 */
public record CardAnswer(Long executionId, String text) {
}
