package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.application.port.BrowserUsageHandle;

/**
 * Control Plane 이 연 로그인 탭({@code tab})과 처음 판정한 최상위 호스트다. {@code release} 를 닫을 때까지 로그인 잠금과 탭 지키기를 쥔다.
 * {@code startUrl} 은 로그인 탭을 열 때 읽은 멈춘 탭의 주소이고, 승인 시간이 지나 다시 요청할 때 이 주소로 다시 연다. 모르면 null 이다.
 */
public record LoginTab(String tab, String loginHost, BrowserUsageHandle release, String startUrl) {

    /** 처음 주소를 모르는 로그인 탭이다. */
    public LoginTab(String tab, String loginHost, BrowserUsageHandle release) {
        this(tab, loginHost, release, null);
    }
}
