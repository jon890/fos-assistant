package com.bifos.assistant.browser.domain;

/** 브라우저 서비스에 보낸 주소 열기가 끝났을 때 서비스가 확인한 까닭이다. */
public final class BrowserNavigationException extends IllegalStateException {
    private final String code;


    public BrowserNavigationException(String code) {
        super("page navigation failed code=" + code);
        this.code = code;
    }


    public String code() {
        return code;
    }
}
