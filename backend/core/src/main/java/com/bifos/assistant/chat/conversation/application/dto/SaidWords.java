package com.bifos.assistant.chat.conversation.application.dto;

import java.time.Instant;

/**
 * 사용자가 대화에 직접 쓴 글 하나다.
 *
 * @param at 보낸 시각
 */
public record SaidWords(Instant at, String text) {
}
