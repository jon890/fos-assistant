package com.bifos.assistant.usage.execution.application.dto;

/**
 * 트리 루트 실행이 어느 대화의 어느 질문에 답했는지다.
 *
 * @param conversationId 대화 번호. 대화가 없는 실행이면 null
 * @param questionMessageId 사람이 보낸 turn 의 질문 메시지 번호. 사람 글 없이 시작했거나 대화를 정리했으면 null
 * @param succeeded 성공으로 끝났는가
 */
public record RootTurn(Long conversationId, Long questionMessageId, boolean succeeded) {
}
