package com.bifos.assistant.browser.lock.application.dto;

/**
 * 맡아 둔 자리나 쥔 차례를 {@code from} 열쇠에서 {@code to} 열쇠가 물려받았다. 앞 일의 탭도 함께 넘긴다(docs/features/browser/browser-lock/design.md
 * 의 「비서 일의 탭」).
 */
public record BrowserWorkHandedOver(Long userId, String from, String to) {
}
