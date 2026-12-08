package com.bifos.assistant.mcp.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.application.dto.BrowserTabs;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.application.dto.LoginScreenCheck;
import com.bifos.assistant.browser.login.domain.type.ScreenVerdict;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.json.JsonMapper;

/** 비서가 로그인이 필요하다고 알리는 도구가 경계와 첫 판단만 보고 카드를 띄우는지 본다(docs/features/browser/in-chat-login/design.md 의 「PR9 비서의 로그인 알림」, 스펙 REQ25). */
class McpBrowserLoginNeededToolTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private final BrowserAgentControl control = mock(BrowserAgentControl.class);
    private final BrowserToolAccess access = mock(BrowserToolAccess.class);
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final LoginPages pages = mock(LoginPages.class);
    private final BrowserLoginRequests requests = mock(BrowserLoginRequests.class);
    private final BrowserToolSites toolSites = mock(BrowserToolSites.class);
    private final McpBrowserLoginNeededTool tool = new McpBrowserLoginNeededTool(control, access, tabs, pages, requests, toolSites);
    private final AgentExecution origin = mock(AgentExecution.class);
    private McpCaller caller;


    @BeforeEach
    void setUp() {
        when(origin.id()).thenReturn(31L);
        when(origin.treeRootId()).thenReturn(30L);
        when(origin.conversationId()).thenReturn(40L);
        caller = mock(McpCaller.class);
        when(caller.user()).thenReturn(OWNER);
        when(caller.originExecution()).thenReturn(origin);
        when(caller.executionId()).thenReturn(31L);
        when(caller.context()).thenReturn(mock(McpCallContext.class));
        when(control.status(OWNER)).thenReturn(AgentControlStatus.ALLOWED);
        when(access.turn(caller)).thenReturn(Optional.empty());
        when(tabs.list(eq(7L), any())).thenReturn(new BrowserTabs(true, List.of(new CdpTarget("T1", "로그인", "https://www.linkedin.com/login"))));
        when(requests.existing(any(), anyLong(), anyString())).thenReturn(Optional.empty());
    }


    @Test
    @DisplayName("인자는 tab_id 하나만 받고, 다른 키나 빈 값이나 너무 긴 번호는 인자 오류다")
    void parsesArguments() {
        assertThat(McpBrowserLoginNeededTool.tabOf(JSON.readTree("{\"tab_id\":\" T1 \"}"))).contains("T1");
        assertThat(McpBrowserLoginNeededTool.tabOf(JSON.readTree("{\"tab_id\":\"T1\",\"password\":\"x\"}"))).isEmpty();
        assertThat(McpBrowserLoginNeededTool.tabOf(JSON.readTree("{\"tab_id\":\"\"}"))).isEmpty();
        assertThat(McpBrowserLoginNeededTool.tabOf(JSON.readTree("{\"tab_id\":\"" + "a".repeat(65) + "\"}"))).isEmpty();
        assertThat(McpBrowserLoginNeededTool.tabOf(JSON.readTree("{}"))).isEmpty();
    }


    @Test
    @DisplayName("판단이 로그인 화면이라 하면 https 만 받는 판단으로 루트 실행에 세고 카드를 청해 login_required 와 근거 한 문장 안내를 준다")
    void loginScreenRequestsCard() {
        when(pages.screen(7L, 31L, 30L, "T1", true)).thenReturn(check(ScreenVerdict.LOGIN));
        when(requests.requestLogin(OWNER, 31L, "T1")).thenReturn(BrowserLoginRequests.REQUESTED);

        Map<String, Object> result = tool.notify(caller, "T1");

        assertThat(result.get("isError")).isEqualTo(false);
        assertThat(text(result)).contains("login_required", "로그인 카드", "근거", "linkedin.com");
        verify(toolSites).record(eq(31L), any(), eq("linkedin.com"));
    }


    @ParameterizedTest
    @EnumSource(value = ScreenVerdict.class, names = {"FAILED", "LIMIT"})
    @DisplayName("판단이 실패하거나 상한이어도 비서가 본 대로 카드를 청한다. 카드가 자기 판단을 다시 한다")
    void judgeFailureStillRequestsCard(ScreenVerdict verdict) {
        when(pages.screen(7L, 31L, 30L, "T1", true)).thenReturn(check(verdict));
        when(requests.requestLogin(OWNER, 31L, "T1")).thenReturn(BrowserLoginRequests.REQUESTED);

        assertThat(text(tool.notify(caller, "T1"))).contains("login_required");
        verify(requests).requestLogin(OWNER, 31L, "T1");
    }


    @Test
    @DisplayName("판단이 로그인 화면이 아니라 하면 카드를 청하지 않고 not_login 이며 화면 글을 돌려주지 않는다")
    void notLoginWritesNothing() {
        when(pages.screen(7L, 31L, 30L, "T1", true)).thenReturn(check(ScreenVerdict.NOT_LOGIN));

        Map<String, Object> result = tool.notify(caller, "T1");

        assertThat(result.get("isError")).isEqualTo(false);
        assertThat(text(result)).contains("not_login");
        verify(requests, never()).requestLogin(any(), anyLong(), anyString());
    }


    @Test
    @DisplayName("같은 실행과 탭으로 띄운 카드가 있으면 탭 목록과 판단 없이 그 카드를 가리키고, 닫혔으면 사용자에게 알리라는 실패다")
    void existingCardSkipsJudge() {
        when(requests.existing(OWNER, 31L, "T1")).thenReturn(Optional.of(BrowserLoginRequests.REQUESTED));
        assertThat(text(tool.notify(caller, "T1"))).contains("login_required", "로그인 카드");

        when(requests.existing(OWNER, 31L, "T1")).thenReturn(Optional.of(BrowserLoginRequests.CLOSED));
        Map<String, Object> closed = tool.notify(caller, "T1");
        assertThat(closed.get("isError")).isEqualTo(true);
        assertThat(text(closed)).contains("이미 닫혔다", "내 브라우저");

        verifyNoInteractions(pages);
        verify(requests, never()).requestLogin(any(), anyLong(), anyString());
    }


    @Test
    @DisplayName("저장한 로그인으로 다시 로그인했거나 탭만 새로 고쳤으면 카드 없이 같은 탭을 다시 읽으라고 한다")
    void reloggedAndRefreshed() {
        when(pages.screen(7L, 31L, 30L, "T1", true)).thenReturn(check(ScreenVerdict.LOGIN));
        when(requests.requestLogin(OWNER, 31L, "T1")).thenReturn(BrowserLoginRequests.RELOGGED, BrowserLoginRequests.REFRESHED);

        assertThat(text(tool.notify(caller, "T1"))).contains("relogged", "다시 읽고");
        assertThat(text(tool.notify(caller, "T1"))).contains("refreshed", "다시 읽어");
    }


    @Test
    @DisplayName("카드 청하기가 겹쳐 빈 결과면 한 번 더 청한다")
    void retriesOnceWhenRequestRaced() {
        when(pages.screen(7L, 31L, 30L, "T1", true)).thenReturn(check(ScreenVerdict.LOGIN));
        when(requests.requestLogin(OWNER, 31L, "T1")).thenThrow(new IllegalStateException("duplicate")).thenReturn(BrowserLoginRequests.REQUESTED);

        assertThat(text(tool.notify(caller, "T1"))).contains("login_required");
        verify(requests, times(2)).requestLogin(OWNER, 31L, "T1");
    }


    @Test
    @DisplayName("목록에 없는 탭, https 가 아닌 화면, 막은 사이트, 대화 없는 실행은 카드를 청하지 않는다")
    void boundaryRefusals() {
        assertThat(text(tool.notify(caller, "OTHER"))).contains("unknown_tab");

        when(pages.screen(7L, 31L, 30L, "T1", true)).thenReturn(new LoginScreenCheck(ScreenVerdict.NOT_HTTPS, "http://old.example.com/", false, "example.com"));
        assertThat(text(tool.notify(caller, "T1"))).contains("not_https");

        when(pages.screen(7L, 31L, 30L, "T1", true)).thenReturn(new LoginScreenCheck(ScreenVerdict.BLOCKED, "", false, ""));
        assertThat(text(tool.notify(caller, "T1"))).contains("blocked_site");

        when(origin.conversationId()).thenReturn(null);
        assertThat(text(tool.notify(caller, "T1"))).contains("no_conversation");

        verify(pages, never()).screen(anyLong(), anyLong(), anyLong(), eq("OTHER"), anyBoolean());
        verify(requests, never()).requestLogin(any(), anyLong(), anyString());
    }


    private static LoginScreenCheck check(ScreenVerdict verdict) {
        return new LoginScreenCheck(verdict, "https://www.linkedin.com/login", true, "linkedin.com");
    }


    private static String text(Map<String, Object> result) {
        return String.valueOf(result.get("content"));
    }
}
