package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.UserBrowser;

/** 켜져 있고 부를 길을 찾아 둔 브라우저다. 탭 목록·읽기·닫기와 화면 조작이 함께 쓴다. */
public record RunningBrowser(UserBrowser browser) {

    public BrowserScreenLink.Target target() {
        return new BrowserScreenLink.Target(browser.browserRef());
    }
}
