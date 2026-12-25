package com.bifos.assistant.browser.login.domain.type;

/**
 * 로그인 탭을 처음 주소로 다시 연 결과다. {@code NO_RESPONSE} 는 탭은 살아 있는데 사이트가 응답하지 않아 새 문서가 열리지 않은 것이고, {@code FAILED} 는 브라우저가
 * 꺼졌거나 탭이 사라졌거나 처음 주소를 몰라 열지 못한 것이다.
 */
public enum TabReopen {
    OPENED,
    NO_RESPONSE,
    FAILED
}
