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
}
