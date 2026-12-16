package com.bifos.assistant.chat.conversation.application.dto;

import java.time.Instant;

/**
 * 저장된 비서 답 하나다.
 *
 * @param content 답 본문
 * @param createdAt 답을 저장한 시각
 */
public record SavedAnswer(String content, Instant createdAt) {
}
