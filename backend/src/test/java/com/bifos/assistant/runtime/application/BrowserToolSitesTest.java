package com.bifos.assistant.runtime.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.runtime.application.dto.RunEvent;
import com.bifos.assistant.runtime.application.dto.RunEventKind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 브라우저 도구의 끝 사건에만 서버가 적은 사이트가 붙는지 본다(docs/features/agent-browser/design.md 의 「PR4 도구 줄의 사이트 이름」). */
class BrowserToolSitesTest {

    private final BrowserToolSites sites = new BrowserToolSites();


    @Test
    @DisplayName("브라우저 도구의 끝 사건은 같은 호출 번호에 적힌 사이트를 detail 로 갖고, 적힌 것이 없으면 비어 있다")
    void attachesRecordedSiteToCompletedBrowserTool() {
        sites.record("call_1", "mail.example.com");

        assertThat(sites.withSite(event(RunEventKind.TOOL_COMPLETED, "mcp__fos_assistant__browser_page_read", "call_1")).detail())
            .isEqualTo("mail.example.com");
        assertThat(sites.withSite(event(RunEventKind.TOOL_COMPLETED, "browser_page_screenshot", "call_2")).detail()).isNull();
    }


    @Test
    @DisplayName("시작 사건과 다른 도구의 사건은 그대로 둔다")
    void leavesOtherEventsAlone() {
        sites.record("call_1", "mail.example.com");

        assertThat(sites.withSite(event(RunEventKind.TOOL_STARTED, "browser_page_read", "call_1")).detail()).isEqualTo("원래");
        assertThat(sites.withSite(event(RunEventKind.TOOL_COMPLETED, "web_search", "call_1")).detail()).isEqualTo("원래");
    }


    @Test
    @DisplayName("최근 기록만 두고 오래된 호출부터 지운다")
    void keepsOnlyRecentCalls() {
        for (int i = 0; i <= BrowserToolSites.MAX_ENTRIES; i++) {
            sites.record("call_" + i, "site" + i + ".example");
        }

        assertThat(sites.site("call_0")).isEmpty();
        assertThat(sites.site("call_" + BrowserToolSites.MAX_ENTRIES)).contains("site" + BrowserToolSites.MAX_ENTRIES + ".example");
    }


    private static RunEvent event(RunEventKind kind, String toolName, String toolCallId) {
        return new RunEvent(kind, null, toolName, "원래", null, null, null, null, null, null, null, null, null, null, null, null, null,
            toolCallId);
    }
}
