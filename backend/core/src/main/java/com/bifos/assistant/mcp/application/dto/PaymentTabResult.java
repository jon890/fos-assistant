package com.bifos.assistant.mcp.application.dto;

import java.util.Map;

/**
 * 결제 넘기기에 쓸 탭 또는 거절 이유다.
 *
 * @param document 승인한 제출로 새로 생긴 결제 문서면 그 문서가 열린 시각. 확실하지 않으면 null 이고 본인 정보를 넣지 않는다
 * @param stopped 넘기기 전에 이미 멈춘 도구 결과. 있으면 그대로 비서에게 준다. 없으면 null
 */
public record PaymentTabResult(String tabId, String refusal, String document, Map<String, Object> stopped) {

    public PaymentTabResult(String tabId, String refusal) {
        this(tabId, refusal, null, null);
    }


    public PaymentTabResult(String tabId, String refusal, String document) {
        this(tabId, refusal, document, null);
    }


    public PaymentTabResult(String tabId, String refusal, Map<String, Object> stopped) {
        this(tabId, refusal, null, stopped);
    }


    public boolean opened() {
        return tabId != null;
    }
}
