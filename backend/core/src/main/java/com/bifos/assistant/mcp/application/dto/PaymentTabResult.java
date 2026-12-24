package com.bifos.assistant.mcp.application.dto;

/**
 * 결제 넘기기에 쓸 탭 또는 거절 이유다.
 *
 * @param document 승인한 제출로 새로 생긴 결제 문서면 그 문서가 열린 시각. 확실하지 않으면 null 이고 본인 정보를 넣지 않는다
 */
public record PaymentTabResult(String tabId, String refusal, String document) {

    public PaymentTabResult(String tabId, String refusal) {
        this(tabId, refusal, null);
    }


    public boolean opened() {
        return tabId != null;
    }
}
