package com.bifos.assistant.browser.login.presentation;

/**
 * 「저장한 로그인」 스위치 바꾸기의 본문이다. 응답은 {@code SavedLoginList} 를 그대로 쓴다. 계약은 docs/features/browser/in-chat-login/design.md 의
 * 「PR2 목록 API」 가 갖는다.
 */
public record SavedLoginSwitchRequest(Boolean enabled) {
}
