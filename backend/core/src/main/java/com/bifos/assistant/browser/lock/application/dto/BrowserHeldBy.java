package com.bifos.assistant.browser.lock.application.dto;

/**
 * 기다리는 일을 막은 붙잡힌 자리다(docs/features/browser/browser-single-screen/design.md 의 「붙잡힌 동안의 기다림」).
 *
 * @param conversationId 확인을 기다리며 화면을 붙잡은 일의 대화 번호. 줄이 모르면 null
 */
public record BrowserHeldBy(Long conversationId) {
}
