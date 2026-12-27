package com.bifos.assistant.chat.contentdraft.infra.projection;

/**
 * 정리할 원고가 있는 대화 하나다.
 *
 * @param userId 지금 대화 주인
 */
public record DraftCleanupRow(Long conversationId, Long userId) {
}
