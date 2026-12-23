package com.bifos.assistant.browser.domain;

import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;

/** 브라우저 서비스에 보낸 주소 열기가 끝났을 때 서비스가 확인한 까닭이다. */
public final class BrowserNavigationException extends IllegalStateException {
    private final String code;
    private final String connectorId;
    private final transient PageDialogs dialogs;


    public BrowserNavigationException(String code) {
        this(code, "");
    }


    public BrowserNavigationException(String code, String connectorId) {
        this(code, connectorId, PageDialogs.NONE);
    }


    /** @param dialogs 떠나는 화면에서 만난 창. 예외 메시지에는 넣지 않는다 */
    public BrowserNavigationException(String code, String connectorId, PageDialogs dialogs) {
        super("page navigation failed code=" + code);
        this.code = code;
        this.connectorId = connectorId;
        this.dialogs = dialogs;
    }


    public String code() {
        return code;
    }


    public String connectorId() {
        return connectorId;
    }


    public PageDialogs dialogs() {
        return dialogs;
    }
}
