package com.bifos.assistant.browser.application.dto;

/**
 * CDP 가 답하는 것을 확인한 브라우저다.
 *
 * @param endpoint 브라우저 번호와 CDP 주소
 * @param restarted 켜짐으로 보였지만 CDP 에 닿지 못해 끄고 다시 켰으면 참이다. 열려 있던 탭은 사라졌고 로그인 프로필은 남아 있다
 */
public record ReachableBrowser(BrowserEndpoint endpoint, boolean restarted) {
}
