package com.bifos.assistant.browser.lock.application.dto;

/**
 * 비서 일이 주소를 연 탭이다(docs/features/browser/browser-lock/design.md 의 「비서 일의 탭」).
 *
 * @param tabId CDP 탭 번호
 * @param reused 그 일의 탭에서 주소만 바꿨으면 참이다. 새 탭을 열었으면 거짓이다
 */
public record BrowserTabOpened(String tabId, boolean reused) {
}
