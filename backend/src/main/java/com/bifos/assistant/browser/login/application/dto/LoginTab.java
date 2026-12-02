package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.application.port.BrowserUsageHandle;

/** Control Plane 이 연 로그인 탭({@code tab})과 처음 판정한 최상위 호스트다. {@code release} 를 닫을 때까지 로그인 잠금과 탭 지키기를 쥔다. */
public record LoginTab(String tab, String loginHost, BrowserUsageHandle release) {
}
