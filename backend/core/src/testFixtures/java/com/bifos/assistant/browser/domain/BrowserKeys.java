package com.bifos.assistant.browser.domain;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 일의 열쇠가 무엇인지는 상관없는 테스트가 쓰는 브라우저 열쇠다. 같은 사용자면 늘 같은 값이다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BrowserKeys {

    public static BrowserKey browser(Long userId) {
        return browser(userId, "turn:1");
    }


    public static BrowserKey browser(Long userId, String work) {
        return new BrowserKey(userId, work);
    }
}
