package com.bifos.assistant.browser.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 관리자가 설정한 목록이 그 호스트와 아래 호스트만 막는지 본다. */
class BlockedSitesTest {

    @Test
    @DisplayName("관리자 목록과 같은 호스트와 그 아래 호스트를 막고, 비슷한 이름과 경로는 막지 않는다")
    void matchesGroupHosts() {
        List<String> sites = List.of("games.example");
        assertThat(BlockedSites.blocked("https://games.example/", sites)).isTrue();
        assertThat(BlockedSites.blocked("https://m.GAMES.EXAMPLE./a?q=x|y", sites)).isTrue();
        assertThat(BlockedSites.blocked("https://a_b.games.example/{x}", sites)).isTrue();
        assertThat(BlockedSites.blocked("https://user:pw@games.example:443/", sites)).isTrue();
        assertThat(BlockedSites.blocked("https://games.example\\@evil.example/", sites)).isTrue();
        assertThat(BlockedSites.blocked("https://notgames.example/", sites)).isFalse();
        assertThat(BlockedSites.blocked("https://games.example.evil.example/", sites)).isFalse();
        assertThat(BlockedSites.blocked("https://evil.example/?next=https://games.example/", sites)).isFalse();
        assertThat(BlockedSites.blocked("not a url", sites)).isFalse();
        assertThat(BlockedSites.blocked(null, sites)).isFalse();
    }


    @Test
    @DisplayName("관리자가 설정하지 않았으면 금융 사이트와 계정 로그인 화면도 열 수 있다")
    void allowsFormerDefaults() {
        assertThat(BlockedSites.blocked("https://kbstar.com/", List.of())).isFalse();
        assertThat(BlockedSites.blocked("https://pay.naver.com/pc/history", List.of())).isFalse();
        assertThat(BlockedSites.blocked("https://nid.naver.com/nidlogin.login", List.of())).isFalse();
    }


    @Test
    @DisplayName("관리자가 넣은 글은 소문자 호스트로 바꾸고, 호스트 이름이 아니면 받지 않는다")
    void normalizesAdminInput() {
        assertThat(BlockedSites.site(" https://Shop.Example.com:443/cart?x=1 ")).contains("shop.example.com");
        assertThat(BlockedSites.site("*.games.example")).contains("games.example");
        assertThat(BlockedSites.site("news.example.com/today")).contains("news.example.com");
        assertThat(BlockedSites.site(".example.org.")).contains("example.org");
        assertThat(BlockedSites.site("localhost")).isEmpty();
        assertThat(BlockedSites.site("exa mple.com")).isEmpty();
        assertThat(BlockedSites.site("example.com:8080")).isEmpty();
        assertThat(BlockedSites.site("한국.example")).isEmpty();
        assertThat(BlockedSites.site(null)).isEmpty();
    }


    @Test
    @DisplayName("로그인 저장 판정은 계정 로그인 화면 묶음만 빼고 나머지 기본 목록과 관리자 목록을 막는다. 에이전트 도구의 판정은 그대로다")
    void loginBlockedSkipsAccountLoginHosts() {
        assertThat(BlockedSites.loginBlocked("https://nid.naver.com/nidlogin.login", List.of())).isFalse();
        assertThat(BlockedSites.loginBlocked("https://accounts.google.com/signin", List.of())).isFalse();
        assertThat(BlockedSites.loginBlocked("https://myaccount.google.com/", List.of())).isTrue();
        assertThat(BlockedSites.loginBlocked("https://obank.kbstar.com/", List.of())).isTrue();
        assertThat(BlockedSites.loginBlocked("https://pay.naver.com/", List.of())).isTrue();
        assertThat(BlockedSites.loginBlocked("https://login.shop.example/", List.of("shop.example"))).isTrue();
        assertThat(BlockedSites.loginBlocked("https://www.linkedin.com/login", List.of())).isFalse();
        assertThat(BlockedSites.loginBlocked("not a url", List.of())).isTrue();
    }
}
