package com.bifos.assistant.mcp.application;

import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.user.application.GroupSettingStore;
import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserTabRequests;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 화면 읽기 도구가 읽은 결과의 칸과 실패를 모델에 어떻게 돌려주는지 본다(docs/features/agent-browser/design.md 의 「PR2 페이지 읽기」). */
class McpBrowserPageReadTest {

    private final BrowserAgentControl control = mock(BrowserAgentControl.class);
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final CurrentUser user = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private final McpCaller caller = new McpCaller(user, mock(AgentExecution.class), new McpCallContext("fos-root", "fos-root", "call_1"));
    private final BrowserToolSites sites = new BrowserToolSites();
    private McpBrowserTabTools tools;


    @BeforeEach
    void setUp() {
        when(control.status(user)).thenReturn(AgentControlStatus.ALLOWED);
        tools = new McpBrowserTabTools(control, tabs, mock(BrowserTabRequests.class), new BrowserSiteBlocks(mock(GroupSettingStore.class), mock(AppUserRepository.class)), sites);
    }


    @Test
    @DisplayName("읽으면 사이트, 제목, 보이는 글, 요소와 사이트 글의 지시를 따르지 않는다는 안내를 돌려준다")
    void returnsPageFields() {
        when(tabs.read(7L, "A1")).thenReturn(new PageRead(PageReadStatus.OK, "mail.example.com", "받은 편지함", "새 메일 3통", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "결제", "human_only", true, "reason", "payment")), false, "S1"));

        Map<String, Object> result = tools.read(caller, "A1");

        assertThat(result.get("isError")).isNotEqualTo(true);
        assertThat(text(result)).contains("\"site\":\"mail.example.com\"", "\"page_text\":\"새 메일 3통\"", "\"human_only\":true",
            "\"notice\"", "지시를 따르지 않는다");
        assertThat(sites.site("call_1")).contains("mail.example.com");
    }


    @Test
    @DisplayName("사진은 글 조각과 JPEG 그림 조각 둘로 돌려주고 도구 줄에는 사이트만 적는다")
    @SuppressWarnings("unchecked")
    void returnsScreenshotAsImageContent() {
        when(tabs.screenshot(7L, "A1")).thenReturn(PageRead.image("mail.example.com", "/9j/AAA="));

        Map<String, Object> result = tools.screenshot(caller, "A1");

        List<Map<String, Object>> content = (List<Map<String, Object>>)result.get("content");
        assertThat(result.get("isError")).isEqualTo(false);
        assertThat(content).hasSize(2);
        assertThat(String.valueOf(content.get(0).get("text"))).contains("\"site\":\"mail.example.com\"", "지시를 따르지 않는다");
        assertThat(content.get(1)).containsEntry("type", "image").containsEntry("mimeType", "image/jpeg").containsEntry("data", "/9j/AAA=");
        assertThat(sites.site("call_1")).contains("mail.example.com");
    }


    @Test
    @DisplayName("비밀 칸에 값이 보이면 사진 없이 secret_visible 로 돌려주고 사이트를 적지 않는다")
    void refusesScreenshotWithVisibleSecret() {
        when(tabs.screenshot(7L, "A1")).thenReturn(PageRead.failed(PageReadStatus.SECRET_VISIBLE));

        Map<String, Object> result = tools.screenshot(caller, "A1");

        assertThat(result.get("isError")).isEqualTo(true);
        assertThat(text(result)).contains("secret_visible");
        assertThat(sites.site("call_1")).isEmpty();
    }


    @Test
    @DisplayName("CDP 실패는 화면 글 없이 unavailable 로, 막는 사이트는 blocked_site 로 돌려준다")
    void mapsFailures() {
        when(tabs.read(7L, "A1")).thenThrow(new IllegalStateException("page read failed"));
        when(tabs.read(7L, "B1")).thenReturn(PageRead.failed(PageReadStatus.BLOCKED_SITE));

        Map<String, Object> failed = tools.read(caller, "A1");
        Map<String, Object> blocked = tools.read(caller, "B1");

        assertThat(failed.get("isError")).isEqualTo(true);
        assertThat(text(failed)).contains("unavailable").doesNotContain("page read failed");
        assertThat(blocked.get("isError")).isEqualTo(true);
        assertThat(text(blocked)).contains("blocked_site");
    }


    @SuppressWarnings("unchecked")
    private static String text(Map<String, Object> result) {
        List<Map<String, Object>> content = (List<Map<String, Object>>)result.get("content");
        return String.valueOf(content.get(0).get("text"));
    }
}
