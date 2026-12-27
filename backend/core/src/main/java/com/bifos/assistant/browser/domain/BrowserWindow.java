package com.bifos.assistant.browser.domain;

/** 브라우저 서비스가 알려 준 창이다. 연 창이 없거나 관계를 조회하지 않은 경우 openerTabId는 빈 글이다. */
public record BrowserWindow(String id, String title, String url, String openerTabId) {

    public BrowserWindow(String id, String title, String url) {
        this(id, title, url, "");
    }
}
