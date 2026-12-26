package com.bifos.assistant.mcp.tool.conversation.application.dto;

import com.fasterxml.jackson.annotation.JsonValue;
import lombok.RequiredArgsConstructor;

/** 지난 대화 도구가 하지 못한 까닭이다. */
public record ConversationFailure(Status status, String message) {

    /** 하지 못한 까닭의 종류다. */
    @RequiredArgsConstructor
    public enum Status {
        /** 지난 대화를 읽을 수 없는 실행이다. */
        NOT_ALLOWED("NOT_ALLOWED"),
        /** 이번 실행에서 부를 수 있는 횟수를 다 썼다. */
        LIMIT("limit"),
        /** 없는 번호, 남의 번호, 지운 대화의 번호다. */
        NOT_FOUND("not_found");


        private final String wire;


        @JsonValue
        public String wire() {
            return wire;
        }
    }
}
