package com.bifos.assistant.chat.attachment.infra.projection;

/**
 * 정리할 관찰의 첨부 하나다. 본문은 싣지 않는다.
 *
 * @param userId 지금 대화 주인
 */
public record ObservationCleanupRow(Long conversationId, Long attachmentId, Long userId) {
}
