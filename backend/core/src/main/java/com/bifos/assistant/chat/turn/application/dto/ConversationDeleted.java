package com.bifos.assistant.chat.turn.application.dto;

/** 사용자가 대화를 지웠다. 커밋한 뒤 그 대화에 열린 사람 넘기기와 승인 대기를 놓을 쪽이 받는다. */
public record ConversationDeleted(Long conversationId) {
}
