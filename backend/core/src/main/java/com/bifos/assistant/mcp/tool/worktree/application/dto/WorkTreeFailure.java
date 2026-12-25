package com.bifos.assistant.mcp.tool.worktree.application.dto;

import com.fasterxml.jackson.annotation.JsonValue;
import lombok.RequiredArgsConstructor;

/** 작업 보드를 읽지 못한 까닭이다. */
public record WorkTreeFailure(Status status, String message) implements WorkTreeReply {

    @RequiredArgsConstructor
    public enum Status {
        /** 루트 실행이 아니다. */
        NOT_ALLOWED("NOT_ALLOWED"),
        /** 완료 범위가 틀렸다. */
        INVALID("invalid"),
        /** 없는 열쇠와 링크, 남의 열쇠다. */
        NOT_FOUND("not_found"),
        UNAVAILABLE("unavailable");


        private final String wire;


        @JsonValue
        public String wire() {
            return wire;
        }
    }
}
