package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import java.net.URI;

/** 켜져 있는 브라우저와 그 CDP 주소다. 탭 목록·읽기·닫기와 화면 조작이 함께 쓴다. */
public record RunningBrowser(UserBrowser browser, URI cdp) {

    public BrowserScreenLink.Target target() {
        return new BrowserScreenLink.Target(browser.containerId(), cdp);
    }
}
