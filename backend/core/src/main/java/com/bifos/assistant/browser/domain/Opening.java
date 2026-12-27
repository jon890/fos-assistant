package com.bifos.assistant.browser.domain;

/** {@link BrowserHost#open} 의 답이다. */
public sealed interface Opening {

    record Opened(BrowserRef browser) implements Opening {
    }

    /** 켜지 못했다. 만든 것은 치웠고, 치우지 못한 것은 {@link BrowserHost#list} 에 남는다. */
    record NotOpened(Reason reason) implements Opening {
    }

    enum Reason {
        /** 만들거나 켜지 못했다. */
        FAILED,
        /** 켠 브라우저가 준비되기 전에 끝났다. */
        EXITED,
        /** 정한 시간 안에 서비스에 닿지 못했거나 있어야 하는 동작이 모자랐다. */
        SERVICE_NOT_READY,
        /** 정한 시간 안에 브라우저가 답하지 않았다. */
        TIMED_OUT
    }
}
