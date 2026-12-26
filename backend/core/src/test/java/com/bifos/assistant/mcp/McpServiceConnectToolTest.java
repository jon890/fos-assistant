package com.bifos.assistant.mcp;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.mcp.browser.application.McpBrowserRetries;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.browser.application.TestBrowserScopes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.domain.BrowserNavigationException;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.runcard.application.BrowserRunFrames;
import com.bifos.assistant.mcp.browser.application.McpServiceConnectTool;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.ServiceConnectRequest;
import com.bifos.assistant.mcp.application.dto.SiteOwner;
import com.bifos.assistant.mcp.application.port.ConnectorSiteOwners;
import com.bifos.assistant.mcp.application.port.ServiceConnectRequests;
import com.bifos.assistant.mcp.browser.application.BrowserShownCodes;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 대화의 사이트 연결 도구다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 연결 도구」, 「PR2 맡는 사이트」). */
class McpServiceConnectToolTest {
    private static final McpBrowserTabDefinitions RESOURCES = new McpBrowserTabDefinitions();

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private final ConnectorSiteOwners owners = mock(ConnectorSiteOwners.class);
    private final ServiceConnectRequests requests = mock(ServiceConnectRequests.class);
    private final BrowserAgentControl control = mock(BrowserAgentControl.class);
    private final BrowserToolAccess access = mock(BrowserToolAccess.class);
    private final BrowserToolSites toolSites = mock(BrowserToolSites.class);
    private final BrowserRunFrames runFrames = mock(BrowserRunFrames.class);
    private final BrowserShownCodes shownCodes = mock(BrowserShownCodes.class);
    private final McpServiceConnectTool tool = new McpServiceConnectTool(owners, requests, control, access, TestBrowserScopes.none(), toolSites, runFrames, new McpBrowserRetries(), RESOURCES, shownCodes);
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
    @DisplayName("인자는 url 이나 connector_id 하나와 불리언 then 만 받고, 다른 키나 빈 주소는 인자 오류다")
    void parsesArguments() {
        assertThat(McpServiceConnectTool.requestOf(JSON.readTree("{\"url\":\" https://timetreeapp.com/ \",\"then\":true}")))
            .contains(new ServiceConnectRequest("https://timetreeapp.com/", true));
        assertThat(McpServiceConnectTool.requestOf(JSON.readTree("{\"url\":\"https://a.example/\"}"))).map(ServiceConnectRequest::then)
            .contains(false);
        assertThat(McpServiceConnectTool.requestOf(JSON.readTree("{\"url\":\"\"}"))).isEmpty();
        assertThat(McpServiceConnectTool.requestOf(JSON.readTree("{\"url\":\"https://a.example/\",\"then\":\"yes\"}"))).isEmpty();
        assertThat(McpServiceConnectTool.requestOf(JSON.readTree("{\"url\":\"https://a.example/\",\"password\":\"x\"}"))).isEmpty();
        assertThat(McpServiceConnectTool.requestOf(JSON.readTree("{\"connector_id\":\" gmail \",\"then\":true}")))
            .contains(ServiceConnectRequest.ofConnector("gmail", true));
        assertThat(McpServiceConnectTool.requestOf(JSON.readTree("{}"))).isEmpty();
        assertThat(McpServiceConnectTool.requestOf(JSON.readTree("{\"url\":\"https://a.example/\",\"connector_id\":\"gmail\"}"))).isEmpty();
        assertThat(McpServiceConnectTool.requestOf(JSON.readTree("{\"connector_id\":\"\"}"))).isEmpty();
    }


    @Test
    @DisplayName("공개 웹 주소가 아니면 열지 않고 invalid_url 이다")
    void refusesInternalAddress() {
        Map<String, Object> result = tool.connect(caller, new ServiceConnectRequest("file:///etc/hosts", false));

        assertThat(text(result)).contains("invalid_url");
        assertThat(result.get("isError")).isEqualTo(true);
        verify(requests, never()).connect(any(), anyLong(), anyString(), anyBoolean(), anyBoolean(), any());
    }


    @Test
    @DisplayName("로그인 제공자의 OAuth 승인 요청 주소는 열지 않고 login_screen 으로 거절해 남은 제공자 세션으로 로그인이 끝나지 않게 한다")
    void refusesOAuthAuthorizeAddress() {
        Map<String, Object> result = tool.connect(caller,
            new ServiceConnectRequest("https://accounts.example.com/o/oauth2/auth?client_id=abc&response_type=code", false));

        assertThat(text(result)).contains("login_screen", "승인 주소");
        verifyNoInteractions(requests);
        verifyNoInteractions(owners);
    }


    @Test
    @DisplayName("주소로 여는 연결은 브라우저 차례가 아니면 탭을 열지 않고 차례가 아니라는 실패로 답한다")
    void urlConnectWaitsForBrowserTurn() {
        Map<String, Object> refusal = McpToolService.jsonFailure(Map.of("status", "not_your_turn"), ToolFailureText.alternative("not_your_turn", "기다린다"));
        when(access.turn(caller)).thenReturn(Optional.of(refusal));

        Map<String, Object> result = tool.connect(caller, new ServiceConnectRequest("https://timetreeapp.com/", false));

        assertThat(result).isSameAs(refusal);
        verify(requests, never()).connect(any(), anyLong(), anyString(), anyBoolean(), anyBoolean(), any());
    }


    @Test
    @DisplayName("연결하는 도중 사람이 가져가면 화면을 이미 열었어도 맞는 글로 한 번만 멈춘 일을 적게 한다")
    void takenWhileConnecting() {
        Map<String, Object> held = McpToolService.jsonFailure(Map.of("status", "human_held"), ToolFailureText.alternative("human_held", "멈춘다"));
        when(requests.connect(any(), anyLong(), anyString(), anyBoolean(), anyBoolean(), any())).thenThrow(new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "held"));
        when(access.humanHeld(caller, "서비스 연결을 마치지 못했다")).thenReturn(held);

        assertThat(tool.connect(caller, new ServiceConnectRequest("https://timetreeapp.com/", false))).isSameAs(held);
        verify(access).humanHeld(any(), anyString());
    }


    @Test
    @DisplayName("플러그인이 맡는 사이트면 브라우저를 열지 않고 그 플러그인의 연결 카드를 청한다")
    void ownedSiteGoesToPluginCard() {
        when(owners.owner(OWNER, "https://mail.google.com/mail/u/0/"))
            .thenReturn(Optional.of(new SiteOwner("gmail", "Gmail", false, "/connections/gmail")));
        when(requests.connectPlugin(OWNER, 31L, "gmail", true)).thenReturn(new LinkedHashMap<>(Map.of(
            "status", ServiceConnectRequests.CONNECTION_REQUESTED, "connector", "gmail", "title", "Gmail")));

        Map<String, Object> result = tool.connect(caller, new ServiceConnectRequest("https://mail.google.com/mail/u/0/", true));

        assertThat(text(result)).contains("connection_requested", "\"connector\":\"gmail\"", "Gmail");
        assertThat(result.get("isError")).isEqualTo(false);
        verify(requests, never()).connect(any(), anyLong(), anyString(), anyBoolean(), anyBoolean(), any());
        verify(control, never()).status(any());
    }


    @Test
    @DisplayName("번호로 부르면 브라우저 스위치를 보지 않고 연결 카드를 청한다")
    void connectorIdGoesToPluginCard() {
        when(control.status(OWNER)).thenReturn(AgentControlStatus.USER_OFF);
        when(requests.connectPlugin(OWNER, 31L, "gmail", false)).thenReturn(new LinkedHashMap<>(Map.of(
            "status", ServiceConnectRequests.CONNECTION_REQUESTED, "connector", "gmail", "title", "Gmail")));

        Map<String, Object> result = tool.connect(caller, ServiceConnectRequest.ofConnector("gmail", false));

        assertThat(text(result)).contains("connection_requested");
        verify(control, never()).status(any());
        verify(owners, never()).owner(any(), anyString());
    }


    @Test
    @DisplayName("이미 연결돼 있으면 성공으로 알리고, 없는 번호는 오류로 알린다")
    void alreadyConnectedAndUnknown() {
        when(requests.connectPlugin(OWNER, 31L, "gmail", false)).thenReturn(new LinkedHashMap<>(Map.of(
            "status", ServiceConnectRequests.ALREADY_CONNECTED, "connector", "gmail", "title", "Gmail")));
        when(requests.connectPlugin(OWNER, 31L, "nope", false)).thenReturn(new LinkedHashMap<>(Map.of("status", ServiceConnectRequests.UNKNOWN_CONNECTOR)));

        Map<String, Object> connected = tool.connect(caller, ServiceConnectRequest.ofConnector("gmail", false));
        Map<String, Object> unknown = tool.connect(caller, ServiceConnectRequest.ofConnector("nope", false));

        assertThat(text(connected)).contains("already_connected", "이미 연결돼 있다");
        assertThat(connected.get("isError")).isEqualTo(false);
        assertThat(text(unknown)).contains("unknown_connector");
        assertThat(unknown.get("isError")).isEqualTo(true);
    }


    @Test
    @DisplayName("플러그인 연결 요청이 실패하면 unavailable 이다")
    void pluginFailure() {
        when(requests.connectPlugin(OWNER, 31L, "gmail", false)).thenThrow(new IllegalStateException("catalog"));

        assertThat(text(tool.connect(caller, ServiceConnectRequest.ofConnector("gmail", false)))).contains("unavailable");
    }


    @Test
    @DisplayName("카탈로그를 읽지 못하면 맡는지 알 수 없어 열지 않는다")
    void catalogFailureDoesNotOpen() {
        when(owners.owner(eq(OWNER), anyString())).thenThrow(new IllegalStateException("catalog"));

        Map<String, Object> result = tool.connect(caller, new ServiceConnectRequest("https://mail.google.com/", false));

        assertThat(text(result)).contains("unavailable");
        verify(requests, never()).connect(any(), anyLong(), anyString(), anyBoolean(), anyBoolean(), any());
    }


    @Test
    @DisplayName("스위치가 꺼졌으면 열지 않고 까닭을 준다")
    void switchedOffRefuses() {
        when(control.status(OWNER)).thenReturn(AgentControlStatus.USER_OFF);
        when(access.refusal(caller, AgentControlStatus.USER_OFF)).thenReturn(new LinkedHashMap<>(Map.of("status", "user_off")));

        assertThat(text(tool.connect(caller, new ServiceConnectRequest("https://timetreeapp.com/", false)))).contains("user_off");
        verify(requests, never()).connect(any(), anyLong(), anyString(), anyBoolean(), anyBoolean(), any());
    }


    @Test
    @DisplayName("사이트 선택을 기다리는 동안에는 카드 번호를 알려 주고 다시 연결하지 않도록 안내한다")
    void waitsForChoice() {
        when(requests.connect(eq(OWNER), eq(31L), eq("https://timetreeapp.com/"), eq(true), eq(true), any()))
            .thenReturn(Map.of("status", "site_change_pending", "cardId", "choice-id", "tab_id", "T1"));

        var result = tool.connect(caller, new ServiceConnectRequest("https://timetreeapp.com/", true));

        assertThat(text(result)).contains("site_change_pending", "choice-id", "다시 요청하지 않는다").doesNotContain("T1");
    }


    @Test
    @DisplayName("사이트가 연결 열기를 거절하면 연결 카드나 재접속을 안내하지 않는다")
    void stopsOnSiteRefusal() {
        when(requests.connect(eq(OWNER), eq(31L), eq("https://timetreeapp.com/"), eq(true), eq(true), any()))
            .thenThrow(new BrowserNavigationException("site_refused_screen"));

        var result = tool.connect(caller, new ServiceConnectRequest("https://timetreeapp.com/", true));

        assertThat(result).containsEntry("isError", true);
        assertThat(text(result)).contains("site_refused", ToolFailureText.ASK_USER).doesNotContain("잠시 뒤 한 번 더");
        verifyNoInteractions(runFrames);
    }


    @Test
    @DisplayName("로그인 카드를 띄우면 도구 줄의 사이트와 카드 탭을 적고 연결했다고 말하지 말라는 결과다. 결과와 인자에 값이 없다")
    void loginCardRecordsSite() {
        Map<String, Object> body = new LinkedHashMap<>(Map.of("status", ServiceConnectRequests.LOGIN_REQUESTED, "tab_id", "T1", "site", "timetreeapp.com"));
        when(requests.connect(eq(OWNER), eq(31L), eq("https://timetreeapp.com/"), eq(true), eq(true), any())).thenReturn(body);

        Map<String, Object> result = tool.connect(caller, new ServiceConnectRequest("https://timetreeapp.com/", true));

        assertThat(text(result)).contains("login_requested", "연결했다고 말하지 않는다").doesNotContain("password");
        verify(toolSites).record(any(), eq("call_1"), eq("timetreeapp.com"));
        BrowserKey browserKey = caller.browserKey();
        verify(runFrames).record(browserKey, 30L, "T1", "timetreeapp.com");
    }


    @Test
    @DisplayName("연결하려고 연 로그인 화면에 앱에 넣을 코드가 떠 있으면 비서가 답의 첫 줄에 그 코드를 적게 한다. 코드가 없으면 코드 이야기를 하지 않는다")
    void loginCardTellsShownCode() {
        Map<String, Object> body = new LinkedHashMap<>(Map.of("status", ServiceConnectRequests.LOGIN_REQUESTED, "tab_id", "T1", "site", "timetreeapp.com"));
        when(requests.connect(eq(OWNER), eq(31L), eq("https://timetreeapp.com/"), eq(true), eq(true), any())).thenAnswer(call -> {
            BiFunction<String, String, Optional<String>> reader = call.getArgument(5);
            Map<String, Object> answer = new LinkedHashMap<>(body);
            reader.apply("T1", "timetreeapp.com").ifPresent(code -> answer.put("code", code));
            return answer;
        });
        when(shownCodes.read(caller, "T1", "timetreeapp.com")).thenReturn(Optional.of("1364319"), Optional.empty());
        var request = new ServiceConnectRequest("https://timetreeapp.com/", true);

        assertThat(text(tool.connect(caller, request))).contains("1364319", "첫 줄에 code 를 굵게", "연결했다고 말하지 않는다");
        assertThat(text(tool.connect(caller, request))).contains("login_requested").doesNotContain("code");
    }


    @Test
    @DisplayName("로그인 화면인지 판단하지 못했으면 화면을 읽어 로그인 화면이면 로그인 알림 도구를 바로 부르고, 이미 로그인된 화면이면 부탁한 일을 이어 가라고 알리며, 화면의 코드를 함께 준다")
    void unjudgedScreenPointsToLoginTool() {
        when(requests.connect(eq(OWNER), eq(31L), eq("https://timetreeapp.com/"), eq(false), eq(true), any())).thenReturn(new LinkedHashMap<>(
            Map.of("status", ServiceConnectRequests.SCREEN_UNJUDGED, "tab_id", "T1", "site", "timetreeapp.com", "code", "1364319")));

        Map<String, Object> result = tool.connect(caller, new ServiceConnectRequest("https://timetreeapp.com/", false));

        assertThat(text(result)).contains("screen_unjudged", "판단하지 못했다", "browser_page_read", "browser_login_needed 를 바로", "1364319", "첫 줄에 code 를 굵게",
            "이미 로그인된 화면이면 로그인 주소를 열지 않고", "함께 부탁한 일을 그 화면에서 이어 간다", "한 번만 다시 부르고", "로그인을 확인하지 못했으면 연결했다고 말하지 않는다")
            .doesNotContain("tab_id", "T1", "로그인 화면이 아니다");
        assertThat(result.get("isError")).isEqualTo(false);
    }


    @Test
    @DisplayName("도구 설명은 작업 지식에 로그인 화면까지 가는 길이 없을 때만 주소로 부르고, 있으면 그 길을 간 뒤 로그인 알림 도구를 부르게 한다")
    void descriptionYieldsToKnownLoginPath() {
        assertThat(tool.definition().get("description").toString())
            .containsSubsequence("길이 없을 때만 공식 웹 주소(url)로 부른다", "길이 있으면", "browser_login_needed");
    }


    @Test
    @DisplayName("로그인 화면이 아니면 현재 화면을 읽어 로그인 주소를 찾으라고 안내한다")
    void notLoginPagePointsToCurrentScreen() {
        when(requests.connect(eq(OWNER), eq(31L), eq("https://timetreeapp.com/"), eq(false), eq(true), any()))
            .thenReturn(new LinkedHashMap<>(Map.of("status", ServiceConnectRequests.NOT_LOGIN_PAGE, "tab_id", "T1", "site", "timetreeapp.com")));

        Map<String, Object> result = tool.connect(caller, new ServiceConnectRequest("https://timetreeapp.com/", false));

        assertThat(text(result)).contains("not_login_page", "지금 화면", "browser_page_read").doesNotContain("tab_id", "T1");
        assertThat(result.get("isError")).isEqualTo(false);
    }


    @SuppressWarnings("unchecked")
    private static String text(Map<String, Object> result) {
        return ((List<Map<String, Object>>)result.get("content")).get(0).get("text").toString();
    }


    @Test
    @DisplayName("서비스 연결의 브라우저 용량 부족은 2초 뒤 한 번만 다시 안내한다")
    void retriesCapacityOnce() {
        String url = "https://timetreeapp.com/";
        when(requests.connect(eq(OWNER), eq(31L), eq(url), eq(true), eq(true), any())).thenThrow(new ApiException(ErrorCode.BROWSER_CAPACITY, "capacity"));
        var request = new ServiceConnectRequest(url, true);

        assertThat(text(tool.connect(caller, request))).contains("\"retry_after_seconds\":2", "\"remaining_attempts\":1");
        assertThat(text(tool.connect(caller, request))).contains("retry_exhausted");
    }
}
