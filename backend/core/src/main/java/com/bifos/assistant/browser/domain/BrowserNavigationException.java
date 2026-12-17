package com.bifos.assistant.browser.domain;

/** 브라우저 서비스에 보낸 주소 열기가 끝났을 때 서비스가 확인한 까닭이다. */
public final class BrowserNavigationException extends IllegalStateException {
    private final String code;
    private final String connectorId;


    public BrowserNavigationException(String code) {
        this(code, "");
    }


    public BrowserNavigationException(String code, String connectorId) {
        super("page navigation failed code=" + code);
        this.code = code;
        this.connectorId = connectorId;
    }


    public String code() {
        return code;
    }


    public String connectorId() {
        return connectorId;
    }
}
