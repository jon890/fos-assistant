package com.bifos.assistant.chat.turn.application.dto;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;

/** 카드 단추로 이미 저장한 사용자 메시지와 그 차례의 시스템 안내다. */
public record CardTurnInput(ChatMessage message, String instruction) {
}
