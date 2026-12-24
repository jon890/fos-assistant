package com.bifos.assistant.browser.domain;

/** 일의 열쇠가 무엇인지는 상관없는 테스트가 쓰는 브라우저 열쇠다. 같은 사용자면 늘 같은 값이다. */
public final class BrowserKeys {

    private BrowserKeys() {
    }


    public static BrowserKey browser(Long userId) {
        return browser(userId, "turn:1");
    }


    public static BrowserKey browser(Long userId, String work) {
        return new BrowserKey(userId, work);
    }
}
