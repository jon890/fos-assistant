package com.bifos.assistant.mcp.browser.domain;

import com.bifos.assistant.browser.domain.BrowserKey;

/** 사용자와 한 실행의 읽기 번호가 속하는 경계다. */
public record ScreenReadReceiptScope(Long userId, Long executionId, Long conversationId, Long agentId, String rootSessionId,
    String sessionId, BrowserKey browser) {

    public boolean complete() {
        return userId != null && executionId != null && conversationId != null && agentId != null
            && bounded(rootSessionId) && bounded(sessionId) && browser != null && bounded(browser.work()) && userId.equals(browser.userId());
    }


    private static boolean bounded(String value) {
        return value != null && !value.isBlank() && value.length() <= 256;
    }


    @Override
    public String toString() {
        return "ScreenReadReceiptScope";
    }
}
