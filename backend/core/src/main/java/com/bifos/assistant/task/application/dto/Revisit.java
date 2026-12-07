package com.bifos.assistant.task.application.dto;

import java.time.Instant;

/**
 * [이어 하기] 를 누른 때 다시 본 멈춤 하나다.
 *
 * @param key 멈춤 열쇠({@code action:<공개 번호>}, {@code ask:<메시지 번호>}, {@code question:<물은 실행 번호>})
 * @param at 멈춘 때. 선택 카드는 그 답을 저장한 때다. 열린 것으로 나오지 않은 선택 카드와 질문이면 null
 * @param conversationId 멈춤의 대화. 열린 것으로 나오지 않은 선택 카드와 질문이면 null
 * @param defaultChat 그 대화가 기본 대화인가
 * @param askIndex 선택 카드의 답하지 않은 첫 카드 순번. 선택 카드가 아니면 null
 * @param questionConversationId 그 질문이 있는 대화. 질문이 없으면 null
 * @param questionMessageId 그 멈춤을 낸 일의 사람 질문 메시지 번호. 없으면 null
 * @param work 일 열쇠. 열린 것으로 나오지 않은 선택 카드와 질문이면 null
 */
public record Revisit(String key, RevisitState state, Instant at, Long conversationId, boolean defaultChat, Integer askIndex,
    Long questionConversationId, Long questionMessageId, String work) {
}
