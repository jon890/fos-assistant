package com.bifos.assistant.browser.domain;

/** 켠 브라우저를 지금 쓸 수 있는가의 답이다. 부르는 쪽이 할 일이 다르면 값을 나눈다(docs/features/browser/browser-runtime/design.md 의 「상태」). */
public enum BrowserHealth {

    /** 그대로 쓴다. */
    USABLE,
    /** 쓰려는 동작이 모자라거나 설정과 다른 버전이다. 껐다 켜면 나아진다. */
    OUTDATED,
    /** 서비스는 살아 있는데 Chromium 이 답하지 않는다. */
    NOT_ANSWERING,
    /** 돌고 있지만 부를 길이 없다. 기다려도 길이 생기지 않는다. */
    UNROUTABLE,
    /** 돌고 있고 길도 있는데 서비스가 답하지 않는다. 서비스는 다시 뜰 수 있어 이것만으로는 끄지 않는다. */
    UNREACHABLE,
    /** 서비스가 거듭 죽어 브라우저가 끝났다. */
    BROKEN_DOWN,
    /** 없거나 다른 까닭으로 끝났다. */
    GONE;


    /** 화면 동작을 부를 길이 없는 상태인가. */
    public boolean withoutRoute() {
        return this == UNROUTABLE || this == BROKEN_DOWN || this == GONE;
    }
}
