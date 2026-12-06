package com.bifos.assistant.task.application.dto;

/**
 * 살아 있는 카드 하나다. 화면이 그 카드로 간다.
 *
 * @param kind {@code approval}, {@code handoff}, {@code ask}, {@code question}
 * @param id 승인과 넘기기의 공개 번호. 그 밖은 null
 * @param messageId 선택 카드가 든 답 메시지 번호. 그 밖은 null
 * @param askIndex 선택 카드의 답하지 않은 첫 카드 순번. 그 밖은 null
 * @param conversationId 그 카드의 대화
 * @param defaultChat 그 대화가 기본 대화인가
 */
public record ResumeTarget(String kind, String id, Long messageId, Integer askIndex, Long conversationId, boolean defaultChat) {
}
