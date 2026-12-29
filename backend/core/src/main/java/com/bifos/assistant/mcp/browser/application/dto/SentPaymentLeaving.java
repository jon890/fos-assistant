package com.bifos.assistant.mcp.browser.application.dto;

import java.util.Map;

/**
 * 비서가 주소를 열기 전의 창이다. 보낸 결제의 탭을 떠났는지 볼 때 쓴다.
 *
 * @param addresses 탭마다 열기 전 주소의 해시. 묶을 결제가 없으면 null, 창을 확인하지 못했으면 비어 있다
 */
public record SentPaymentLeaving(Map<String, String> addresses) {
    public static final SentPaymentLeaving NONE = new SentPaymentLeaving(null);
}
