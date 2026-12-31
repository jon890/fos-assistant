package com.bifos.assistant.chat.conversation.application.dto;

import java.util.List;

/** 사용자와 대화 번호까지 확인할 수 있는, 직접 쓴 질문의 조각이다. */
public record TypedQuestion(Long conversationId, List<String> words) {
}
