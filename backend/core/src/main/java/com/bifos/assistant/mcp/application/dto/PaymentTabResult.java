package com.bifos.assistant.mcp.application.dto;

import java.util.Map;

/**
 * 결제 넘기기에 쓸 탭 또는 거절 이유다.
 *
 * @param stopped 넘기기 전에 이미 멈춘 도구 결과. 있으면 그대로 비서에게 준다. 없으면 null
 */
public record PaymentTabResult(String tabId, String refusal, Map<String, Object> stopped) {

    public PaymentTabResult(String tabId, String refusal) {
        this(tabId, refusal, null);
    }


    public boolean opened() {
        return tabId != null;
    }
}
