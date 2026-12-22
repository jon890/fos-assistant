package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.application.port.BrowserUsageHandle;

/**
 * Control Plane 이 연 로그인 탭({@code tab})과 처음 판정한 최상위 호스트다. {@code release} 를 닫을 때까지 로그인 잠금과 탭 지키기를 쥔다.
 * {@code startUrl} 은 로그인 탭을 열 때 읽은 멈춘 탭의 주소이고, 승인 시간이 지나 다시 요청할 때 이 주소로 다시 연다. 모르면 null 이다.
 * {@code stuckTab} 은 이 로그인 탭을 연 멈춘 탭이다. 로그인이 끝나면 그 탭을 {@code workUrl} 로 돌린다. 모르면 null 이다.
 * {@code workUrl} 은 로그인을 시작할 때 기억한 작업 주소다. 비서가 그 탭에서 마지막으로 일하던 화면이고({@code BrowserWorkPages}), 모르면 null 이다.
 */
public record LoginTab(String tab, String loginHost, BrowserUsageHandle release, String startUrl, String stuckTab, String workUrl,
                       boolean anonymousForm) {

    public LoginTab(String tab, String loginHost, BrowserUsageHandle release, String startUrl, String stuckTab, String workUrl) {
        this(tab, loginHost, release, startUrl, stuckTab, workUrl, false);
    }

    /** 작업 주소를 모르는 로그인 탭이다. */
    public LoginTab(String tab, String loginHost, BrowserUsageHandle release, String startUrl, String stuckTab) {
        this(tab, loginHost, release, startUrl, stuckTab, null);
    }


    /** 처음 주소와 멈춘 탭을 모르는 로그인 탭이다. */
    public LoginTab(String tab, String loginHost, BrowserUsageHandle release) {
        this(tab, loginHost, release, null, null);
    }


    /** 멈춘 탭을 모르는 로그인 탭이다. */
    public LoginTab(String tab, String loginHost, BrowserUsageHandle release, String startUrl) {
        this(tab, loginHost, release, startUrl, null);
    }
}
