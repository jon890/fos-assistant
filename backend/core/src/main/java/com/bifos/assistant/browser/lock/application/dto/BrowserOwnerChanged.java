package com.bifos.assistant.browser.lock.application.dto;

/**
 * 그 사용자의 브라우저 주인이 바뀌었을 수 있다. 가져오기, 돌려주기, 넘기기 카드의 열고 닫힘이 낸다. 받은 쪽은 사람 차지를 다시 읽는다
 * (docs/features/browser/browser-lock/design.md 의 「주인 판정」 의 빠른 판정).
 */
public record BrowserOwnerChanged(Long userId) {
}
