package com.bifos.assistant.browser.login.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 답 끝 유지 안내 줄이 부르는 사이트 이름표(docs/features/browser/login-keep/design.md 의 「답 끝 안내 줄」)를 본다. */
@DisplayName("로그인 사이트 이름표")
class LoginSitesTest {

    @Test
    @DisplayName("쿠팡과 카카오는 이름표의 한국어 이름으로 부르고, 이름표에 없는 사이트는 도메인 그대로 부른다")
    void namesKnownSitesAndKeepsUnknownDomain() {
        assertThat(LoginSites.name("coupang.com")).isEqualTo("쿠팡");
        assertThat(LoginSites.name("kakao.com")).isEqualTo("카카오");
        assertThat(LoginSites.name("example.org")).isEqualTo("example.org");
    }


    @Test
    @DisplayName("간편 로그인 제공자 Apple 과 Facebook 도 이름표가 있고, 이름표의 이름으로 사이트를 대소문자 없이 찾는다")
    void findsProviderSiteByName() {
        assertThat(LoginSites.name("apple.com")).isEqualTo("Apple");
        assertThat(LoginSites.name("facebook.com")).isEqualTo("Facebook");
        assertThat(LoginSites.siteOfName("apple")).contains("apple.com");
        assertThat(LoginSites.siteOfName(" 카카오 ")).contains("kakao.com");
        assertThat(LoginSites.siteOfName("모르는 곳")).isEmpty();
        assertThat(LoginSites.siteOfName(null)).isEmpty();
    }


    @Test
    @DisplayName("이름표의 서비스 도메인(wanted.co.kr)으로 물어도 등록 도메인(wanted.jobs)과 같은 이름이고, 두 도메인은 어느 쪽으로 물어도 같은 서비스다")
    void namesServiceDomain() {
        assertThat(LoginSites.name("wanted.jobs")).isEqualTo("원티드");
        assertThat(LoginSites.name("wanted.co.kr")).isEqualTo("원티드");
        assertThat(LoginSites.serviceDomains("wanted.co.kr")).containsExactly("wanted.jobs", "wanted.co.kr");
        assertThat(LoginSites.cookieDomain("wanted.co.kr", "id.wanted.jobs")).as("표시를 위해 쿠키 삭제 범위를 넓히지 않는다").isFalse();
        assertThat(LoginSites.cookieDomain("wanted.jobs", "www.wanted.co.kr")).isTrue();
        assertThat(LoginSites.serviceDomains("example.org")).containsExactly("example.org");
    }


    @Test
    @DisplayName("값을 넣을 줄은 호스트가 든 서비스 도메인이고, 그 서비스 밖의 호스트(간편 로그인 제공자 등)는 줄이 없다")
    void picksServiceSiteOfHost() {
        assertThat(LoginSites.serviceSite("wanted.co.kr", "id.wanted.jobs")).contains("wanted.jobs");
        assertThat(LoginSites.serviceSite("wanted.jobs", "www.wanted.co.kr")).contains("wanted.co.kr");
        assertThat(LoginSites.serviceSite("shop-example.com", "login.shop-example.com")).contains("shop-example.com");
        assertThat(LoginSites.serviceSite("shop-example.com", "accounts.google.com")).isEmpty();
        assertThat(LoginSites.serviceSite("wanted.jobs", "wanted.co.kr.evil-example.com")).isEmpty();
        assertThat(LoginSites.serviceSite("", "accounts.google.com")).isEmpty();
    }
}
