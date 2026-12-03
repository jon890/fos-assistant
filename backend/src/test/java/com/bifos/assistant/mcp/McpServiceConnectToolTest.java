package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.runcard.application.BrowserRunFrames;
import com.bifos.assistant.mcp.browser.application.McpServiceConnectTool;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.ServiceConnectRequest;
import com.bifos.assistant.mcp.application.dto.SiteOwner;
import com.bifos.assistant.mcp.application.port.ConnectorSiteOwners;
import com.bifos.assistant.mcp.application.port.ServiceConnectRequests;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 대화의 사이트 연결 도구다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 연결 도구」, 「PR2 맡는 사이트」). */
class McpServiceConnectToolTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private final ConnectorSiteOwners owners = mock(ConnectorSiteOwners.class);
    private final ServiceConnectRequests requests = mock(ServiceConnectRequests.class);
    private final BrowserAgentControl control = mock(BrowserAgentControl.class);
    private final BrowserToolAccess access = mock(BrowserToolAccess.class);
    private final BrowserToolSites toolSites = mock(BrowserToolSites.class);
    private final BrowserRunFrames runFrames = mock(BrowserRunFrames.class);
    private final McpServiceConnectTool tool = new McpServiceConnectTool(owners, requests, control, access, toolSites, runFrames);
    private McpCaller caller;


    @BeforeEach
    void setUp() {
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(31L);
        when(origin.treeRootId()).thenReturn(30L);
        when(origin.conversationId()).thenReturn(40L);
        caller = new McpCaller(OWNER, origin, new McpCallContext("root", "root", "call_1"));
        when(control.status(OWNER)).thenReturn(AgentControlStatus.ALLOWED);
        when(access.canStart(caller)).thenReturn(true);
        when(owners.owner(eq(OWNER), anyString())).thenReturn(Optional.empty());
    }


    @Test
    @DisplayName("인자는 url 과 불리언 then 만 받고, 다른 키나 빈 주소는 인자 오류다")
    void parsesArguments() {
        assertThat(McpServiceConnectTool.requestOf(JSON.readTree("{\"url\":\" https://timetreeapp.com/ \",\"then\":true}")))
            .contains(new ServiceConnectRequest("https://timetreeapp.com/", true));
        assertThat(McpServiceConnectTool.requestOf(JSON.readTree("{\"url\":\"https://a.example/\"}"))).map(ServiceConnectRequest::then)
            .contains(false);
        assertThat(McpServiceConnectTool.requestOf(JSON.readTree("{\"url\":\"\"}"))).isEmpty();
        assertThat(McpServiceConnectTool.requestOf(JSON.readTree("{\"url\":\"https://a.example/\",\"then\":\"yes\"}"))).isEmpty();
        assertThat(McpServiceConnectTool.requestOf(JSON.readTree("{\"url\":\"https://a.example/\",\"password\":\"x\"}"))).isEmpty();
    }


    @Test
    @DisplayName("공개 웹 주소가 아니면 열지 않고 invalid_url 이다")
    void refusesInternalAddress() {
        Map<String, Object> result = tool.connect(caller, new ServiceConnectRequest("file:///etc/hosts", false));

        assertThat(text(result)).contains("invalid_url");
        assertThat(result.get("isError")).isEqualTo(true);
        verify(requests, never()).connect(any(), anyLong(), anyString(), anyBoolean(), anyBoolean());
    }


    @Test
    @DisplayName("플러그인이 맡는 사이트면 브라우저를 열지 않고 plugin_site 와 번호, 상태, 연결 화면 주소를 준다")
    void ownedSiteGoesToPlugin() {
        when(owners.owner(OWNER, "https://mail.google.com/mail/u/0/"))
            .thenReturn(Optional.of(new SiteOwner("gmail", "Gmail", true, false, "/connections/gmail")));

        Map<String, Object> result = tool.connect(caller, new ServiceConnectRequest("https://mail.google.com/mail/u/0/", false));

        assertThat(text(result)).contains("plugin_site", "\"connector\":\"gmail\"", "\"connected\":false", "/connections/gmail");
        verify(requests, never()).connect(any(), anyLong(), anyString(), anyBoolean(), anyBoolean());
        verify(control, never()).status(any());
    }


    @Test
    @DisplayName("관리자가 쓰지 않게 한 플러그인의 사이트면 열지 않고 plugin_disabled 와 알림 줄이다")
    void disabledPluginLeavesNotice() {
        when(owners.owner(OWNER, "https://tossinvest.com/")).thenReturn(Optional.of(new SiteOwner("tossinvest", "토스증권", false, false, "/x")));

        Map<String, Object> result = tool.connect(caller, new ServiceConnectRequest("https://tossinvest.com/", false));

        assertThat(text(result)).contains("plugin_disabled");
        verify(owners).noticeDisabled(31L);
        verify(requests, never()).connect(any(), anyLong(), anyString(), anyBoolean(), anyBoolean());
    }


    @Test
    @DisplayName("카탈로그를 읽지 못하면 맡는지 알 수 없어 열지 않는다")
    void catalogFailureDoesNotOpen() {
        when(owners.owner(eq(OWNER), anyString())).thenThrow(new IllegalStateException("catalog"));

        Map<String, Object> result = tool.connect(caller, new ServiceConnectRequest("https://mail.google.com/", false));

        assertThat(text(result)).contains("unavailable");
        verify(requests, never()).connect(any(), anyLong(), anyString(), anyBoolean(), anyBoolean());
    }


    @Test
    @DisplayName("스위치가 꺼졌으면 열지 않고 까닭을 준다")
    void switchedOffRefuses() {
        when(control.status(OWNER)).thenReturn(AgentControlStatus.USER_OFF);
        when(access.refusal(caller, AgentControlStatus.USER_OFF)).thenReturn(new LinkedHashMap<>(Map.of("status", "user_off")));

        assertThat(text(tool.connect(caller, new ServiceConnectRequest("https://timetreeapp.com/", false)))).contains("user_off");
        verify(requests, never()).connect(any(), anyLong(), anyString(), anyBoolean(), anyBoolean());
    }


    @Test
    @DisplayName("로그인 카드를 띄우면 도구 줄의 사이트와 카드 탭을 적고 연결했다고 말하지 말라는 결과다. 결과와 인자에 값이 없다")
    void loginCardRecordsSite() {
        Map<String, Object> body = new LinkedHashMap<>(Map.of("status", ServiceConnectRequests.LOGIN_REQUESTED, "tab_id", "T1", "site", "timetreeapp.com"));
        when(requests.connect(OWNER, 31L, "https://timetreeapp.com/", true, true)).thenReturn(body);

        Map<String, Object> result = tool.connect(caller, new ServiceConnectRequest("https://timetreeapp.com/", true));

        assertThat(text(result)).contains("login_requested", "연결했다고 말하지 않는다").doesNotContain("password");
        verify(toolSites).record(any(), eq("call_1"), eq("timetreeapp.com"));
        verify(runFrames).record(7L, 30L, "T1", "timetreeapp.com");
    }


    @Test
    @DisplayName("로그인 화면이 아니면 탭 번호를 주고 그 탭을 읽어 로그인 주소를 찾으라고 한다")
    void notLoginPageGivesTab() {
        when(requests.connect(OWNER, 31L, "https://timetreeapp.com/", false, true))
            .thenReturn(new LinkedHashMap<>(Map.of("status", ServiceConnectRequests.NOT_LOGIN_PAGE, "tab_id", "T1", "site", "timetreeapp.com")));

        Map<String, Object> result = tool.connect(caller, new ServiceConnectRequest("https://timetreeapp.com/", false));

        assertThat(text(result)).contains("not_login_page", "\"tab_id\":\"T1\"", "browser_page_read");
        assertThat(result.get("isError")).isEqualTo(false);
    }


    @SuppressWarnings("unchecked")
    private static String text(Map<String, Object> result) {
        return ((List<Map<String, Object>>)result.get("content")).get(0).get("text").toString();
    }
}
