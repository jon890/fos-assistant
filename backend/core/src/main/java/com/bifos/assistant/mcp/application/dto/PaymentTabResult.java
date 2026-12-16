package com.bifos.assistant.mcp.application.dto;

/** 결제 넘기기에 쓸 탭 또는 거절 이유다. */
public record PaymentTabResult(String tabId, String refusal) {
    public boolean opened() {
        return tabId != null;
    }
}
