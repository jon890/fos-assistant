package com.bifos.assistant.runtime.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.runtime.application.dto.RunEvent;
import com.bifos.assistant.runtime.application.dto.RunEventKind;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 브라우저 도구의 끝 사건에만 서버가 적은 사이트가 붙는지 본다(docs/features/browser/agent-browser/design.md 의 「PR4 도구 줄의 사이트 이름」). */
class BrowserToolSitesTest {

    private final BrowserToolSites sites = new BrowserToolSites();


    @Test
    @DisplayName("브라우저 도구의 끝 사건은 같은 실행, 같은 호출 번호에 적힌 사이트를 detail 로 갖고, 적힌 것이 없으면 비어 있다")
    void attachesRecordedSiteToCompletedBrowserTool() {
        sites.record(31L, "call_1", "mail.example.com");

        assertThat(sites.withSite(31L, event(RunEventKind.TOOL_COMPLETED, "mcp__fos_assistant__browser_page_read", "call_1")).detail())
            .isEqualTo("mail.example.com");
        assertThat(sites.withSite(31L, event(RunEventKind.TOOL_COMPLETED, "browser_page_screenshot", "call_2")).detail()).isNull();
        // 호출 번호가 같아도 다른 실행의 사이트는 붙지 않는다
        assertThat(sites.withSite(32L, event(RunEventKind.TOOL_COMPLETED, "browser_page_read", "call_1")).detail()).isNull();
    }


    @Test
    @DisplayName("간편인증 판정은 같은 실행의 직접 호출과 중계 호출 끝에만 붙고 사이트 이름에 섞이지 않는다")
    void attachesSimpleAuthDecision() {
        sites.recordSimpleAuth(31L, "call_1", "unsupported_screen split_frames");
        for (String tool : List.of("mcp__fos_assistant__browser_simple_auth_request", "tool_call")) {
            assertThat(sites.withSite(31L, event(RunEventKind.TOOL_COMPLETED, tool, "call_1")).detail()).isEqualTo("unsupported_screen split_frames");
        }
        assertThat(sites.site(31L, "call_1")).isEmpty();
        assertThat(sites.withSite(32L, event(RunEventKind.TOOL_COMPLETED, "tool_call", "call_1")).detail()).isEqualTo("원래");
    }


    @Test
    @DisplayName("할 일 끝내기 도구의 완료, 확인, 대화에서 시작함 상태만 같은 실행의 직접 호출과 중계 호출 끝에 붙인다")
    void attachesFollowUpCompletionStatus() {
        sites.recordFollowUpDone(31L, "call_1", "done");
        sites.recordFollowUpDone(31L, "call_2", "confirm");
        sites.recordFollowUpDone(31L, "call_3", "confirm_exists");
        sites.recordFollowUpDone(31L, "call_4", "할 일 제목");
        sites.recordFollowUpDone(31L, "call_5", "started");

        for (String tool : List.of("mcp__fos_assistant__follow_up_done", "tool_call")) {
            assertThat(sites.withSite(31L, event(RunEventKind.TOOL_COMPLETED, tool, "call_1")).detail()).isEqualTo("done");
            assertThat(sites.withSite(31L, event(RunEventKind.TOOL_COMPLETED, tool, "call_2")).detail()).isEqualTo("confirm");
            assertThat(sites.withSite(31L, event(RunEventKind.TOOL_COMPLETED, tool, "call_3")).detail()).isEqualTo("confirm_exists");
            assertThat(sites.withSite(31L, event(RunEventKind.TOOL_COMPLETED, tool, "call_5")).detail()).isEqualTo("started");
        }
        assertThat(sites.withSite(31L, event(RunEventKind.TOOL_COMPLETED, "follow_up_done", "call_4")).detail()).isNull();
        assertThat(sites.withSite(32L, event(RunEventKind.TOOL_COMPLETED, "follow_up_done", "call_1")).detail()).isNull();
        assertThat(sites.site(31L, "call_1")).isEmpty();
    }


    @Test
    @DisplayName("시작 사건과 다른 도구의 사건은 그대로 둔다")
    void leavesOtherEventsAlone() {
        sites.record(31L, "call_1", "mail.example.com");

        assertThat(sites.withSite(31L, event(RunEventKind.TOOL_STARTED, "browser_page_read", "call_1")).detail()).isEqualTo("원래");
        assertThat(sites.withSite(31L, event(RunEventKind.TOOL_COMPLETED, "web_search", "call_1")).detail()).isEqualTo("원래");
    }


    @Test
    @DisplayName("최근 기록만 두고 오래된 호출부터 지운다")
    void keepsOnlyRecentCalls() {
        for (int i = 0; i <= BrowserToolSites.MAX_ENTRIES; i++) {
            sites.record(31L, "call_" + i, "site" + i + ".example");
        }

        assertThat(sites.site(31L, "call_0")).isEmpty();
        assertThat(sites.site(31L, "call_" + BrowserToolSites.MAX_ENTRIES)).contains("site" + BrowserToolSites.MAX_ENTRIES + ".example");
    }


    private static RunEvent event(RunEventKind kind, String toolName, String toolCallId) {
        return new RunEvent(kind, null, toolName, "원래", null, null, null, null, null, null, null, null, null, null, null, null, null,
            toolCallId);
    }
}
