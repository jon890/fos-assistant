package com.bifos.assistant.memory.application.dto;

/**
 * 모델이 지식 문서 하나를 보관하려는 요청이다(ADR-20261203 / personal-knowledge).
 *
 * @param memoryId 보관할 문서 번호
 * @param externalRead 그 대화가 바깥 글을 읽었는가. 기록에 남긴다
 */
public record KnowledgeArchiveRequest(Long memoryId, Long executionId, Long conversationId, boolean externalRead) {
}
