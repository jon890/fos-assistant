package com.bifos.assistant.usage.execution.application.dto;

/**
 * 같은 까닭으로 거절한 같은 화면 도구의 호출 수다.
 *
 * @param reason 거절한 까닭의 정해 둔 코드
 * @param tool 화면 도구의 원래 이름
 */
public record BrowserDeniedCount(String reason, String tool, long count) {
}
