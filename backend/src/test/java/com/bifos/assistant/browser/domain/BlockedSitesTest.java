package com.bifos.assistant.browser.domain;

import static org.assertj.core.api.Assertions.assertThat;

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
}
