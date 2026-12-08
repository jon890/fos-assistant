package com.bifos.assistant.browser.application.port;

import java.net.URI;

/**
 * 켠 직후의 브라우저에서 「이전 세션 이어서 열기」 가 되살린 탭을 닫는다. 쿠키는 그대로 둔다.
 *
 * <p>켜기가 CDP 응답을 확인한 뒤, 브라우저를 {@code RUNNING} 으로 열어 주기 전에 부른다. 실패해도 켜기를 막지 않는다.
 */
public interface BrowserStartupTabs {

    void trim(Long browserId, URI cdp);
}
