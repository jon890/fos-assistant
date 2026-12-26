package com.bifos.assistant.browser.simpleauth.domain.type;

/** 본인 정보를 넣을 창을 준비한 결과다. */
public enum SimpleAuthWindow {
    /** 새로 연 창이다. */
    READY,
    /** 새 창을 열었다. 비서가 화면을 다시 준비한다. */
    REOPENED,
    FAILED
}
