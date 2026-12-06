package com.bifos.assistant.browser.application.port;

import java.net.URI;

/** 브라우저를 쓸 수 있는 상태로 바꾸기 전에 대기 중인 쿠키 삭제를 처리한다. */
public interface BrowserStartupCookies {

    void clearPending(Long userId, URI endpoint);
}
