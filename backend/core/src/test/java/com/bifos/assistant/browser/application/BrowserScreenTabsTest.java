package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.domain.CdpTarget;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 화면 사건 {@code tabs} 의 항목마다 등록 도메인 {@code site} 를 두는지 본다(docs/features/browser/handoff-screen/design.md 의 「서버의 비서 글(3번)」 5). */
@DisplayName("화면 사건 탭 목록의 사이트")
class BrowserScreenTabsTest {

    @Test
    @DisplayName("탭마다 주소의 등록 도메인을 site 로 두고, IP 주소와 about:blank 와 공개 접미사 아래가 아닌 호스트는 null 이다. 지금 칸은 그대로다")
    void addsSitePerTab() {
        List<Map<String, Object>> views = BrowserScreenTabs.views(List.of(
            new CdpTarget("T1", "네이버", "https://nid.naver.com/nidlogin.login"),
            new CdpTarget("T2", "공유기", "http://192.168.0.1/login"),
            new CdpTarget("T3", "빈 탭", "about:blank"),
            new CdpTarget("T4", "내부", "https://intranet/login")), "T1", Set.of("T2"));

        assertThat(views).extracting(view -> view.get("site")).containsExactly("naver.com", null, null, null);
        assertThat(views.getFirst()).containsEntry("id", "T1").containsEntry("active", true).containsEntry("agent", false)
            .containsEntry("url", "https://nid.naver.com/nidlogin.login");
        assertThat(views.get(1)).containsEntry("agent", true).containsKey("site");
    }
}
