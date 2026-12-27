package com.bifos.assistant.browser.domain;

/** 브라우저 서비스가 지금 화면의 렌더러가 죽었다고 답했다. 죽은 창의 번호를 담아, 부르는 쪽이 그 창만 정리하게 한다. */
public final class CrashedTabException extends IllegalStateException {

    private final String tabId;


    public CrashedTabException(String tabId) {
        super("browser tab crashed", new ScreenFailure(ScreenFailure.Kind.CRASHED, ""));
        this.tabId = tabId;
    }


    public String tabId() {
        return tabId;
    }
}
