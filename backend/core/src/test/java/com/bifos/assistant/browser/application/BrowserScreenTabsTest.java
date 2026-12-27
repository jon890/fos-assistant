package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.domain.BrowserWindow;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 화면 사건 {@code screen} 이 지금 화면의 등록 도메인 {@code site} 를 두는지 본다(docs/features/browser/handoff-screen/design.md 의 「서버의 비서 글(3번)」 5). */
@DisplayName("화면 사건 지금 화면의 사이트")
class BrowserScreenTabsTest {

    @Test
    @DisplayName("지금 화면 주소의 등록 도메인을 site 로 두고, IP 주소와 about:blank 와 공개 접미사 아래가 아닌 호스트는 null 이다. 제목과 주소, 딸린 창 여부는 그대로다")
    void addsSiteForCurrentScreen() {
        var naver = BrowserScreenTabs.screen(new BrowserWindow("T1", "네이버", "https://nid.naver.com/nidlogin.login"), true);

        assertThat(naver).containsEntry("site", "naver.com").containsEntry("title", "네이버")
            .containsEntry("url", "https://nid.naver.com/nidlogin.login").containsEntry("attached", true);
        assertThat(Stream.of("http://192.168.0.1/login", "about:blank", "https://intranet/login")
            .map(url -> BrowserScreenTabs.screen(new BrowserWindow("T2", "기타", url), false))
            .map(view -> view.get("site"))).containsOnlyNulls();
    }
}
