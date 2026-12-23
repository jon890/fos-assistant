package com.bifos.assistant.mcp.browser.application.dto;

import java.util.Map;

/**
 * 구매 탭 허락으로 한 화면 조작의 도구 결과 본문이다. {@code refused} 면 허락 조건을 어겨 하지 않은 거절이다.
 *
 * @param body 모델에게 줄 JSON 본문. 화면 글과 넣은 글은 없다
 */
public record PurchaseActOutcome(boolean refused, Map<String, Object> body, String nextTab) {
    public PurchaseActOutcome(boolean refused, Map<String, Object> body) {
        this(refused, body, null);
    }


    public PurchaseActOutcome with(Map<String, Object> next) {
        return new PurchaseActOutcome(refused, next, nextTab);
    }
}
