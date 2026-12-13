package com.bifos.assistant.browser.login.domain.type;

/**
 * 로그인 상태 유지 선택이나 유지 질문 단추를 누른 결과다(docs/features/browser/login-keep/design.md 「켜고 누르는 경계」). 켠 사이트에는 {@link #PRESSED}
 * 만 센다(스펙 REQ3 의 "실제로 켰을 때만"). 저장하지 않는다.
 */
public enum KeepPress {
    /** 누르지 않았거나, 눌렀으나 켜지지 않았다. */
    NONE,
    /** 이미 켜져 있어 누르지 않았다. */
    ALREADY,
    /** 같은 문서의 같은 요소를 이미 해 봐서 다시 누르지 않았다. */
    TRIED,
    /** 서버가 눌러 켰다. 유지 질문 단추면 눌렀다. */
    PRESSED
}
