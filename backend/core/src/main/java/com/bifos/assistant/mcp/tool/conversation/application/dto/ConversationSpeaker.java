package com.bifos.assistant.mcp.tool.conversation.application.dto;

import com.fasterxml.jackson.annotation.JsonValue;
import lombok.RequiredArgsConstructor;

/** 지난 대화의 줄을 말한 쪽이다. */
@RequiredArgsConstructor
public enum ConversationSpeaker {
    USER("user"),
    ASSISTANT("assistant");


    private final String wire;


    public static ConversationSpeaker of(boolean fromUser) {
        return fromUser ? USER : ASSISTANT;
    }


    @JsonValue
    public String wire() {
        return wire;
    }
}
