package com.bifos.assistant.mcp.browser.application.dto;

/** 한 브리핑 서비스의 재시도를 세는 식별자와 상한을 썼을 때의 다음 행동이다. */
public record BrowserRetryService(String id, String exhaustedNext) {
}
