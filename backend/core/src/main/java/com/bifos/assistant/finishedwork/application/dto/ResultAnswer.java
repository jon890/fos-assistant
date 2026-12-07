package com.bifos.assistant.finishedwork.application.dto;

/**
 * 끝남인 맡긴 일의 결과를 전한 답 메시지다. 조회 도구가 그 답 본문을 링크로 연다(docs/features/agent/work-tree/design.md 의 「조회 도구(PR1)」).
 *
 * @param conversationId 그 답이 있는 대화의 내부 번호
 * @param messageId 답 메시지 번호
 */
public record ResultAnswer(Long conversationId, Long messageId) {
}
