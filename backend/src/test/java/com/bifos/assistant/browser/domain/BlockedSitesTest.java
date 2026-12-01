package com.bifos.assistant.browser.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 기본 막는 사이트 목록이 그 호스트와 아래 호스트만 막는지 본다. */
class BlockedSitesTest {

    @Test
    @DisplayName("목록의 호스트와 그 아래 호스트를 막고, 대소문자와 끝의 점은 같게 본다")
    void blocksSiteAndSubdomains() {
        assertThat(BlockedSites.blocked("https://kbstar.com/")).isTrue();
        assertThat(BlockedSites.blocked("https://OBANK.KBSTAR.COM./quics")).isTrue();
        assertThat(BlockedSites.blocked("https://nid.naver.com/user2/help/myInfo")).isTrue();
        assertThat(BlockedSites.blocked("https://www.hometax.go.kr/")).isTrue();
        assertThat(BlockedSites.blocked("https://www.kbstar.com/a?q=x|y")).isTrue();
        assertThat(BlockedSites.blocked("https://a_b.kbstar.com/{x}")).isTrue();
        assertThat(BlockedSites.blocked("https://user:pw@kbstar.com:443/")).isTrue();
        assertThat(BlockedSites.blocked("https://kbstar.com\\@evil.example/")).isTrue();
    }


    @Test
    @DisplayName("이름이 비슷한 다른 사이트와 같은 회사의 다른 서비스, 읽지 못하는 주소는 막지 않는다")
    void doesNotBlockLookalikes() {
        assertThat(BlockedSites.blocked("https://notkbstar.com/")).isFalse();
        assertThat(BlockedSites.blocked("https://kbstar.com.example.com/")).isFalse();
        assertThat(BlockedSites.blocked("https://evil.example/?next=https://kbstar.com/")).isFalse();
        assertThat(BlockedSites.blocked("https://mail.google.com/")).isFalse();
        assertThat(BlockedSites.blocked("https://shopping.naver.com/")).isFalse();
        assertThat(BlockedSites.blocked("not a url")).isFalse();
        assertThat(BlockedSites.blocked(null)).isFalse();
    }


    @Test
    @DisplayName("관리자가 더한 사이트도 그 호스트와 아래 호스트를 막는다")
    void blocksExtraSites() {
        assertThat(BlockedSites.blocked("https://m.games.example/play", List.of("games.example"))).isTrue();
        assertThat(BlockedSites.blocked("https://notgames.example/", List.of("games.example"))).isFalse();
        assertThat(BlockedSites.blocked("https://kbstar.com/", List.of())).isTrue();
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
        assertThat(BlockedSites.blocked("https://nid.naver.com/nidlogin.login")).isTrue();
        assertThat(BlockedSites.loginBlocked("https://myaccount.google.com/", List.of())).isTrue();
        assertThat(BlockedSites.loginBlocked("https://obank.kbstar.com/", List.of())).isTrue();
        assertThat(BlockedSites.loginBlocked("https://pay.naver.com/", List.of())).isTrue();
        assertThat(BlockedSites.loginBlocked("https://login.shop.example/", List.of("shop.example"))).isTrue();
        assertThat(BlockedSites.loginBlocked("https://www.linkedin.com/login", List.of())).isFalse();
        assertThat(BlockedSites.loginBlocked("not a url", List.of())).isTrue();
    }
}
