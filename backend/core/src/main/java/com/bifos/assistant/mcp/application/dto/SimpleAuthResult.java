package com.bifos.assistant.mcp.application.dto;

/** 간편인증 도구 상태와 원격 화면으로 넘겼을 때만 남기는 판정 사유다. */
public record SimpleAuthResult(String status, String reason) {
    public SimpleAuthResult(String status) {
        this(status, null);
    }
}
