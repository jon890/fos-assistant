package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.BrowserWorkPages;
import com.bifos.assistant.mcp.browser.application.dto.BrowserScopeRoot;
import com.bifos.assistant.mcp.browser.application.dto.BrowserScopeAccess;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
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
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.application.dto.LoginScreenCheck;
import com.bifos.assistant.browser.login.domain.type.ScreenVerdict;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.mcp.application.dto.LoginCardResult;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.mockito.InOrder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.json.JsonMapper;

/** 비서가 로그인이 필요하다고 알리는 도구가 경계와 첫 판단만 보고 카드를 띄우는지 본다(docs/features/browser/in-chat-login/design.md 의 「PR9 비서의 로그인 알림」, 스펙 REQ25). */
class McpBrowserLoginNeededToolTest {
    private static final McpBrowserTabDefinitions RESOURCES = new McpBrowserTabDefinitions();

    private static final String CODE_TEXT = "남은 시간 5분 00초\n7자리 인증코드";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private final BrowserAgentControl control = mock(BrowserAgentControl.class);
    private final BrowserToolAccess access = mock(BrowserToolAccess.class);
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final LoginPages pages = mock(LoginPages.class);
    private final BrowserLoginRequests requests = mock(BrowserLoginRequests.class);
    private final BrowserToolSites toolSites = mock(BrowserToolSites.class);
    private final McpBrowserTabTools pageTools = mock(McpBrowserTabTools.class);
    private final BrowserOwnedSites ownedSites = mock(BrowserOwnedSites.class);
    private final McpBrowserLoginNeededTool tool = new McpBrowserLoginNeededTool(control, access, tabs, pages, requests, toolSites, pageTools, TestBrowserScopes.none(), RESOURCES, new BrowserWorkPages(), new BrowserShownCodes(tabs, ownedSites, mock(BrowserPurchaseGrant.class)));
    private final AgentExecution origin = mock(AgentExecution.class);
    private McpCaller caller;


    @BeforeEach
    void setUp() {
        when(origin.id()).thenReturn(31L);
        when(origin.treeRootId()).thenReturn(30L);
        when(origin.conversationId()).thenReturn(40L);
        when(origin.subtaskId()).thenReturn(null);
        caller = new McpCaller(OWNER, origin, mock(McpCallContext.class));
        when(control.status(OWNER)).thenReturn(AgentControlStatus.ALLOWED);
        when(access.turn(caller)).thenReturn(Optional.empty());
        var page = new BrowserWindow("T1", "로그인", "https://www.linkedin.com/login");
        BrowserKey browserKey = caller.browserKey();
        when(tabs.current(browserKey)).thenReturn(Optional.of(page));
        when(tabs.list(eq(browserKey), any())).thenReturn(new BrowserTabs(true, List.of(page)));
        when(requests.existing(any(), anyLong(), anyString())).thenReturn(Optional.empty());
        when(requests.existingAt(any(), anyLong(), anyString())).thenReturn(Optional.empty());
        when(pageTools.open(eq(caller), anyString())).thenReturn(McpToolService.success("{\"status\":\"ok\"}"));
        when(pageTools.openAccount(eq(caller), anyString())).thenReturn(McpToolService.success("{\"status\":\"ok\"}"));
    }


    @Test
    @DisplayName("로그인 도구는 현재 화면을 쓰므로 탭을 받지 않고, 선택 문자열 message, url, account 와 선택 불리언 check_only 만 받으며 message 설명이 40자와 금지 값을 알린다")
    void onlyOptionalMessage() {
        var schema = JSON.valueToTree(tool.definition()).path("inputSchema");
        assertThat(schema.path("properties").propertyNames()).containsExactly("message", "url", "account", "check_only");
        assertThat(schema.path("properties").path("message").path("type").asString()).isEqualTo("string");
        assertThat(schema.path("properties").path("message").path("description").asString()).contains("40자", "카드 번호", "비밀번호", "옮기지");
        assertThat(schema.path("required").isMissingNode()).isTrue();
        assertThat(schema.path("additionalProperties").booleanValue()).isFalse();
    }


    @Test
    @DisplayName("로그인 주소로 화면을 보기 전에 알릴 때도 message 를 쓰라고 도구 설명과 message 설명이 함께 알린다. 빠지면 넘겨받은 화면에 비서 글이 없다")
    void asksMessageWithUrl() {
        var definition = JSON.valueToTree(tool.definition());
        assertThat(definition.path("description").asString()).contains("url 로 부를 때도").contains("message 에");
        assertThat(definition.path("description").asString()).doesNotContain("(선택)");
        assertThat(definition.path("inputSchema").path("properties").path("message").path("description").asString()).contains("url 로 화면을 보기 전에 알릴 때도 쓴다");
    }


    @Test
    @DisplayName("간편인증으로 로그인하는 일과 간편인증 화면에는 이 도구를 부르지 말고 간편인증 카드 도구를 쓰라고 도구 설명이 알린다. 빠지면 간편인증 요청이 아이디 로그인 카드로 간다")
    void descriptionLeavesSimpleAuthToItsTool() {
        var description = JSON.valueToTree(tool.definition()).path("description").asString();
        assertThat(description).contains("browser_simple_auth_request 를 쓸 수 있으면", "간편인증 화면에는 부르지 않고");
    }


    @Test
    @DisplayName("message 를 주면 다듬지 않은 원문 그대로 로그인 요청에 넘긴다. 자르기는 넘기기를 적는 쪽이 한다")
    void passesMessageToRequest() {
        BrowserKey browserKey = caller.browserKey();
        when(pages.screenForLoginRequest(browserKey, 31L, 30L, "T1", true)).thenReturn(check(ScreenVerdict.LOGIN));
        when(requests.requestLogin(OWNER, 31L, "T1", "비밀번호를 넣어 주세요\n", true, false, false)).thenReturn(LoginCardResult.of(BrowserLoginRequests.REQUESTED));

        assertThat(text(tool.notify(caller, "비밀번호를 넣어 주세요\n", null))).contains("login_required");
        verify(requests).requestLogin(OWNER, 31L, "T1", "비밀번호를 넣어 주세요\n", true, false, false);
    }


    @Test
    @DisplayName("코드가 아직 뜨지 않은 창이면 짧게 기다려 다시 읽고, 사이트가 띄운 코드를 카드 결과에 담아 비서가 답에 적게 한다. 우리카드처럼 앱에 숫자를 넣는 로그인에서 코드를 못 읽었다고 답하지 않게 한다")
    void returnsCodeShownForApp() {
        loginCard();
        when(ownedSites.sites(caller)).thenReturn(Optional.of(List.of()));
        when(tabs.readLeavingAlerts(eq(caller.browserKey()), any(), any()))
            .thenReturn(codeScreen(CODE_TEXT, "T1", Map.of("ref", "e1", "kind", "button", "label", "확인")),
                codeScreen(CODE_TEXT, "T1", Map.of("ref", "e9", "kind", "input", "label", "", "readonly", true, PageRead.SHOWN_CODE, "1364319")));

        var body = JSON.readTree(JSON.valueToTree(tool.notify(caller, null, null).get("content")).path(0).path("text").asString());

        assertThat(body.path("status").asString()).isEqualTo("login_required");
        assertThat(body.path("code").asString()).isEqualTo("1364319");
        assertThat(body.path("site").asString()).isEqualTo("linkedin.com");
        assertThat(body.path("message").asString()).contains("첫 줄에 code 를 굵게", "근거");
        InOrder order = inOrder(tabs, requests);
        order.verify(tabs, times(2)).readLeavingAlerts(eq(caller.browserKey()), any(), any());
        order.verify(requests).requestLogin(OWNER, 31L, "T1", null, true, false, false);
    }


    @Test
    @DisplayName("사람이 넣은 인증번호, 다른 탭의 코드, 서로 다른 코드 둘, 읽기 실패는 코드 없이 로그인 카드만 띄운다. 코드가 아닌 숫자를 비서가 말하지 않게 한다")
    void cardStaysWithoutCertainCode() {
        loginCard();
        Map<String, Object> shown = Map.of("ref", "e9", "kind", "input", "label", "", "readonly", true, PageRead.SHOWN_CODE, "1364319");
        when(ownedSites.sites(caller)).thenReturn(Optional.of(List.of()));
        for (ScreenRead read : List.of(codeScreen("앱에서 확인해 주세요", "T1", Map.of("ref", "e1", "kind", "input", "label", "인증번호", PageRead.SHOWN_CODE, "839201")),
            codeScreen("앱에서 확인해 주세요", "T2", shown), codeScreen("앱에서 확인해 주세요", "T1", shown, Map.of("ref", "e10", "kind", "input", "label", "", "readonly", true, PageRead.SHOWN_CODE, "7730915")),
            ScreenRead.failed(PageReadStatus.UNKNOWN_TAB))) {
            when(tabs.readLeavingAlerts(eq(caller.browserKey()), any(), any())).thenReturn(read);
            assertThat(text(tool.notify(caller, null, null))).contains("login_required").doesNotContain("\"code\"", "839201", "1364319");
        }
        when(tabs.readLeavingAlerts(eq(caller.browserKey()), any(), any())).thenReturn(new ScreenRead("T1",
            new PageRead(PageReadStatus.OK, "pay.example.com", "로그인", "", false, List.of(shown), false, "", "", false), null));
        assertThat(text(tool.notify(caller, null, null))).contains("login_required").doesNotContain("\"code\"", "1364319");
        when(tabs.readLeavingAlerts(eq(caller.browserKey()), any(), any())).thenThrow(new IllegalStateException("unreachable"));
        assertThat(text(tool.notify(caller, null, null))).contains("login_required").doesNotContain("\"code\"");
    }


    @Test
    @DisplayName("코드를 읽는 사이 사람이 화면을 가져갔으면 로그인 카드를 띄우지 않고 차례를 기다린다. 사람이 쓰는 화면 위에 카드가 뜨지 않게 한다")
    void noCardWhenHumanTakesScreen() {
        loginCard();
        when(ownedSites.sites(caller)).thenReturn(Optional.of(List.of()));
        when(tabs.readLeavingAlerts(eq(caller.browserKey()), any(), any())).thenThrow(new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "held"));

        tool.notify(caller, null, null);

        verify(access).humanHeld(eq(caller), anyString());
        verify(requests, never()).requestLogin(any(), anyLong(), anyString(), any(), anyBoolean(), anyBoolean(), anyBoolean());
    }


    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("비서가 주소나 계정 화면으로 로그인을 알려도 그 화면에 뜬 코드를 카드와 함께 받는다. 저장한 로그인으로 끝났으면 코드를 주지 않는다")
    void addressCallReturnsShownCode(boolean account) {
        String login = "https://www.linkedin.com/login";
        String mine = account ? "https://www.linkedin.com/me" : null;
        when(pages.screenForLoginRequest(caller.browserKey(), 31L, 30L, "T1", true)).thenReturn(check(ScreenVerdict.LOGIN));
        when(requests.requestLoginAt(OWNER, 31L, "T1", "linkedin.com", null, false)).thenReturn(LoginCardResult.of(BrowserLoginRequests.REQUESTED),
            LoginCardResult.of(BrowserLoginRequests.RELOGGED));
        when(ownedSites.sites(caller)).thenReturn(Optional.of(List.of()));
        when(tabs.readLeavingAlerts(eq(caller.browserKey()), any(), any()))
            .thenReturn(codeScreen("앱에 숫자코드를 넣어 주세요", "T1", Map.of("ref", "e9", "kind", "input", "label", "", "readonly", true, PageRead.SHOWN_CODE, "1364319")));

        assertThat(text(tool.notify(caller, null, login, mine))).contains("login_required", "1364319", "첫 줄에 code 를 굵게");
        assertThat(text(tool.notify(caller, null, login, mine))).contains("relogged").doesNotContain("1364319");
        verify(pageTools, times(account ? 0 : 2)).open(caller, login);
    }


    @Test
    @DisplayName("브라우저가 꺼져 있으면 사용자에게 켜 달라고 하지 않고, 비서가 사이트를 다시 열어 로그인 화면까지 들어간 뒤 다시 부르게 한다")
    void stoppedBrowserIsReopenedByAssistant() {
        when(tabs.current(caller.browserKey())).thenReturn(Optional.empty());

        Map<String, Object> result = tool.notify(caller, null, null);

        assertThat(result.get("isError")).isEqualTo(true);
        assertThat(text(result)).contains("browser_stopped", "browser_page_open", "켜 달라고 하지 않는다", "다시 부른다", "열지 못하면").doesNotContain("바로 알린다");
        verify(requests, never()).requestLogin(any(), anyLong(), anyString(), any(), anyBoolean(), anyBoolean(), anyBoolean());
    }


    private void loginCard() {
        when(pages.screenForLoginRequest(caller.browserKey(), 31L, 30L, "T1", true)).thenReturn(check(ScreenVerdict.LOGIN));
        when(requests.requestLogin(OWNER, 31L, "T1", null, true, false, false)).thenReturn(LoginCardResult.of(BrowserLoginRequests.REQUESTED));
    }


    @SafeVarargs
    private static ScreenRead codeScreen(String text, String tab, Map<String, Object>... rows) {
        return new ScreenRead(tab, new PageRead(PageReadStatus.OK, "pc.linkedin.com", "로그인", text, false, List.of(rows), false, "", "", false), null);
    }


    @Test
    @DisplayName("판단이 로그인 화면이라 하면 https 만 받는 판단으로 루트 실행에 세고 카드를 청해 login_required 와 근거 한 문장 안내를 준다")
    void loginScreenRequestsCard() {
        BrowserKey browserKey = caller.browserKey();
        when(pages.screenForLoginRequest(browserKey, 31L, 30L, "T1", true)).thenReturn(check(ScreenVerdict.LOGIN));
        when(requests.requestLogin(OWNER, 31L, "T1", null, true, false, false)).thenReturn(LoginCardResult.of(BrowserLoginRequests.REQUESTED));

        Map<String, Object> result = tool.notify(caller, null, null);

        assertThat(result.get("isError")).isEqualTo(false);
        assertThat(text(result)).contains("login_required", "로그인 카드", "근거", "linkedin.com");
        verify(toolSites).record(eq(31L), any(), eq("linkedin.com"));
    }


    @ParameterizedTest
    @EnumSource(value = ScreenVerdict.class, names = {"FAILED", "LIMIT"})
    @DisplayName("판단이 실패하거나 상한이어도 비서가 본 대로 카드를 청한다. 카드가 자기 판단을 다시 한다")
    void judgeFailureStillRequestsCard(ScreenVerdict verdict) {
        BrowserKey browserKey = caller.browserKey();
        when(pages.screenForLoginRequest(browserKey, 31L, 30L, "T1", true)).thenReturn(check(verdict));
        when(requests.requestLogin(OWNER, 31L, "T1", null, true, false, false)).thenReturn(LoginCardResult.of(BrowserLoginRequests.REQUESTED));

        assertThat(text(tool.notify(caller, null, null))).contains("login_required");
        verify(requests).requestLogin(OWNER, 31L, "T1", null, true, false, false);
    }


    @Test
    @DisplayName("지금 화면이 사이트의 오류 페이지면 카드를 띄우지 않고, 맞는 주소를 찾아 다시 알리라고 page_error 로 답한다")
    void errorPageAsksForAnotherAddress() {
        when(pages.screenForLoginRequest(caller.browserKey(), 31L, 30L, "T1", true)).thenReturn(check(ScreenVerdict.PAGE_ERROR));

        Map<String, Object> result = tool.notify(caller, null, null);

        assertThat(result.get("isError")).isEqualTo(true);
        assertThat(text(result)).contains("page_error", "같은 주소를 한 번만 다시", "맞는 주소를 찾아").doesNotContain("login_required");
        verify(requests, never()).requestLogin(any(), anyLong(), anyString(), any(), anyBoolean(), anyBoolean(), anyBoolean());
    }


    @Test
    @DisplayName("판단이 로그인 화면이 아니라 하면 카드를 청하지 않고 not_login 이며 화면 글을 돌려주지 않는다")
    void notLoginWritesNothing() {
        BrowserKey browserKey = caller.browserKey();
        when(pages.screenForLoginRequest(browserKey, 31L, 30L, "T1", true)).thenReturn(check(ScreenVerdict.NOT_LOGIN));

        Map<String, Object> result = tool.notify(caller, null, null);

        assertThat(result.get("isError")).isEqualTo(false);
        assertThat(text(result)).contains("not_login");
        verify(requests, never()).requestLogin(any(), anyLong(), anyString(), any());
    }


    @Test
    @DisplayName("같은 실행과 탭으로 띄운 카드가 있으면 탭 목록과 판단 없이 그 카드를 가리키고, 닫혔으면 사용자에게 알리라는 실패다")
    void existingCardSkipsJudge() {
        when(requests.existing(OWNER, 31L, "T1")).thenReturn(Optional.of(LoginCardResult.of(BrowserLoginRequests.REQUESTED)));
        assertThat(text(tool.notify(caller, null, null))).contains("login_required", "로그인 카드");

        when(requests.existing(OWNER, 31L, "T1")).thenReturn(Optional.of(LoginCardResult.of(BrowserLoginRequests.CLOSED)));
        Map<String, Object> closed = tool.notify(caller, null, null);
        assertThat(closed.get("isError")).isEqualTo(true);
        assertThat(text(closed)).contains("이미 닫혔다", "로그인이 필요해 멈췄다").doesNotContain("내 브라우저");

        verifyNoInteractions(pages);
        verify(requests, never()).requestLogin(any(), anyLong(), anyString(), any());
    }


    @Test
    @DisplayName("저장한 로그인으로 다시 로그인했거나 탭만 새로 고쳤으면 카드 없이 같은 탭을 다시 읽으라고 한다")
    void reloggedAndRefreshed() {
        BrowserKey browserKey = caller.browserKey();
        when(pages.screenForLoginRequest(browserKey, 31L, 30L, "T1", true)).thenReturn(check(ScreenVerdict.LOGIN));
        when(requests.requestLogin(OWNER, 31L, "T1", null, true, false, false)).thenReturn(LoginCardResult.of(BrowserLoginRequests.RELOGGED), LoginCardResult.of(BrowserLoginRequests.REFRESHED));

        assertThat(text(tool.notify(caller, null, null))).contains("relogged", "다시 읽고").doesNotContain("다시 부르지 않는다");
        assertThat(text(tool.notify(caller, null, null))).contains("refreshed", "다시 읽어");
    }


    @Test
    @DisplayName("카드 요청이 겹치면 모델의 다음 호출에서 카드를 다시 요청한다")
    void retriesOnceWhenRequestRaced() {
        BrowserKey browserKey = caller.browserKey();
        when(pages.screenForLoginRequest(browserKey, 31L, 30L, "T1", true)).thenReturn(check(ScreenVerdict.LOGIN));
        when(requests.requestLogin(OWNER, 31L, "T1", null, true, false, false)).thenThrow(new IllegalStateException("duplicate")).thenReturn(LoginCardResult.of(BrowserLoginRequests.REQUESTED));

        assertThat(text(tool.notify(caller, null, null))).contains("login_card", "remaining_attempts");
        verify(requests).requestLogin(OWNER, 31L, "T1", null, true, false, false);
        assertThat(text(tool.notify(caller, null, null))).contains("카드를 띄웠다");
        verify(requests, times(2)).requestLogin(OWNER, 31L, "T1", null, true, false, false);
    }


    @Test
    @DisplayName("목록에 없는 탭, https 가 아닌 화면, 공개 웹이 아닌 주소, 대화 없는 실행은 카드를 청하지 않는다")
    void boundaryRefusals() {
        var other = new BrowserWindow("OTHER", "다른 화면", "https://example.com/");
        BrowserKey browserKey = caller.browserKey();
        when(tabs.current(browserKey)).thenReturn(Optional.of(other), Optional.of(new BrowserWindow("T1", "로그인", "https://www.linkedin.com/login")));
        assertThat(text(tool.notify(caller, null, null))).contains("page_changed");

        when(pages.screenForLoginRequest(browserKey, 31L, 30L, "T1", true)).thenReturn(new LoginScreenCheck(ScreenVerdict.NOT_HTTPS, "http://old.example.com/", false, "example.com"));
        assertThat(text(tool.notify(caller, null, null))).contains("not_https");

        when(pages.screenForLoginRequest(browserKey, 31L, 30L, "T1", true)).thenReturn(new LoginScreenCheck(ScreenVerdict.BLOCKED, "", false, ""));
        assertThat(text(tool.notify(caller, null, null))).contains("non_public_address");

        when(origin.conversationId()).thenReturn(null);
        assertThat(text(tool.notify(caller, null, null))).contains("no_conversation");

        verify(pages, never()).screen(any(), anyLong(), anyLong(), eq("OTHER"), anyBoolean());
        verify(requests, never()).requestLogin(any(), anyLong(), anyString(), any());
    }


    @Test
    @DisplayName("로그인 화면 조작이 끝나지 않았으면 자동 재요청 없이 기다릴 이유와 확인할 곳을 알린다")
    void protectedScreenWaits() {
        UUID card = UUID.randomUUID();
        when(requests.blockingLogin(OWNER, 40L)).thenReturn(Optional.of(card));
        when(requests.requestLoginAt(OWNER, 31L, "T1", "coupang.com", null, false)).thenThrow(BrowserLogins.busy());

        var result = tool.notify(caller, null, "https://login.coupang.com/login/login.pang");

        assertThat(text(result)).contains("login_busy", "내 브라우저", "waiting", "cardId", card.toString()).doesNotContain("T1");
        verify(requests).requestLoginAt(OWNER, 31L, "T1", "coupang.com", null, false);
    }


    @Test
    @DisplayName("사이트를 바꾸기 전에 고를 카드의 공개 번호를 알리고 추가 로그인을 요청하지 않도록 한다")
    void choiceResponse() {
        UUID id = UUID.fromString("0190f5b4-0000-7000-8000-000000000001");
        when(requests.requestLoginAt(OWNER, 31L, "T1", "coupang.com", null, false)).thenReturn(new LoginCardResult(BrowserLoginRequests.SITE_CHANGE_PENDING, id));

        var result = tool.notify(caller, null, "https://login.coupang.com/login/login.pang");

        assertThat(text(result)).contains("site_change_pending", id.toString(), "다시 요청하지 않는다");
    }


    @Test
    @DisplayName("지금 화면에서 부른 답에는 카드의 공개 번호를 넣지 않는다. 비서가 받는 답의 모양은 카드 번호를 형으로 받기 전과 같다")
    void currentScreenAnswerHidesCardId() {
        UUID id = UUID.fromString("0190f5b4-0000-7000-8000-000000000001");
        BrowserKey browserKey = caller.browserKey();
        when(pages.screenForLoginRequest(browserKey, 31L, 30L, "T1", true)).thenReturn(check(ScreenVerdict.LOGIN));
        when(requests.requestLogin(OWNER, 31L, "T1", null, true, false, false)).thenReturn(new LoginCardResult(BrowserLoginRequests.SITE_CHANGE_PENDING, id),
            new LoginCardResult(BrowserLoginRequests.REQUESTED, id));

        assertThat(text(tool.notify(caller, null, null))).contains("site_change_pending").doesNotContain(id.toString(), "cardId");
        assertThat(text(tool.notify(caller, null, null))).contains("login_required").doesNotContain(id.toString(), "cardId");
    }


    @Test
    @DisplayName("PR10: url 을 주면 화면 열기 도구로 그 주소를 이 실행의 탭에 열고, 화면 판단 없이 그 사이트(등록 도메인)로 로그인 요청을 청해 login_required 를 준다")
    void urlOpensLoginAddressAndRequestsBySite() {
        when(requests.requestLoginAt(OWNER, 31L, "T1", "coupang.com", "로그인해 주세요", false)).thenReturn(LoginCardResult.of(BrowserLoginRequests.REQUESTED));

        Map<String, Object> result = tool.notify(caller, "로그인해 주세요", "https://login.coupang.com/login/login.pang");

        assertThat(result.get("isError")).isEqualTo(false);
        assertThat(text(result)).contains("login_required", "로그인 카드", "coupang.com");
        verify(pageTools).open(caller, "https://login.coupang.com/login/login.pang");
        BrowserKey browserKey = caller.browserKey();
        verify(pages).settle(browserKey, "T1");
        verify(pages, never()).screen(any(), anyLong(), anyLong(), anyString(), anyBoolean());
        verify(toolSites).record(eq(31L), any(), eq("coupang.com"));
    }


    @Test
    @DisplayName("PR10: url 로 연 화면이 쿠키로 이미 로그인돼 있으면 not_login 으로 카드 없이 화면을 다시 읽어 이어 가고 같은 사이트로 다시 부르지 말라고 한다")
    void urlAlreadyLoggedInIsNotLogin() {
        when(requests.requestLoginAt(OWNER, 31L, "T1", "coupang.com", null, false)).thenReturn(LoginCardResult.of(BrowserLoginRequests.NOT_LOGIN));

        Map<String, Object> result = tool.notify(caller, null, "https://login.coupang.com/login/login.pang");

        assertThat(result.get("isError")).isEqualTo(false);
        assertThat(text(result)).contains("not_login", "browser_page_read", "같은 사이트로 이 도구를 다시 부르지 않는다").doesNotContain("login_required");
    }


    @Test
    @DisplayName("PR10: url 로 저장한 로그인을 마치면 relogged 로 화면을 다시 읽고 이어 가며 같은 사이트로 다시 부르지 말라고 한다")
    void urlReloggedResumes() {
        when(requests.requestLoginAt(OWNER, 31L, "T1", "coupang.com", null, false)).thenReturn(LoginCardResult.of(BrowserLoginRequests.RELOGGED));

        assertThat(text(tool.notify(caller, null, "https://login.coupang.com/login/login.pang"))).contains("relogged", "다시 읽고",
            "같은 사이트로 이 도구를 다시 부르지 않는다");
    }


    @Test
    @DisplayName("PR10: 같은 실행과 사이트로 이미 띄운 카드가 있으면 주소를 다시 열지 않고 그 카드를 가리킨다")
    void urlSecondCallPointsToSameCard() {
        when(requests.existingAt(OWNER, 31L, "coupang.com")).thenReturn(Optional.of(LoginCardResult.of(BrowserLoginRequests.REQUESTED)));

        assertThat(text(tool.notify(caller, null, "https://www.coupang.com/np/mypage"))).contains("login_required");
        verify(pageTools, never()).open(any(), anyString());
        verify(requests, never()).requestLoginAt(any(), anyLong(), anyString(), anyString(), any(), anyBoolean());
    }


    @Test
    @DisplayName("PR10: http 주소, 공개 웹이 아닌 주소, OAuth 승인 주소는 열지 않고 카드도 청하지 않는다")
    void urlBoundaryRefusals() {
        assertThat(text(tool.notify(caller, null, "http://www.coupang.com/login"))).contains("not_https");
        assertThat(text(tool.notify(caller, null, "https://127.0.0.1/login"))).contains("invalid_url");
        assertThat(text(tool.notify(caller, null, "file:///etc/passwd"))).contains("invalid_url");
        assertThat(text(tool.notify(caller, null, "https://accounts.google.com/o/oauth2/v2/auth?client_id=a&redirect_uri=https%3A%2F%2Fx.example%2Fcb"
            + "&response_type=code&scope=openid"))).doesNotContain("login_required");

        verify(pageTools, never()).open(any(), anyString());
        verify(requests, never()).requestLoginAt(any(), anyLong(), anyString(), anyString(), any(), anyBoolean());
    }


    @Test
    @DisplayName("PR10: 화면 열기 도구가 거절하면(차례 아님, 맡는 플러그인 사이트 등) 그 결과를 그대로 돌려주고 카드를 청하지 않는다")
    void urlOpenRefusalPassesThrough() {
        Map<String, Object> refusal = McpToolService.jsonFailure(Map.of("status", "not_your_turn", "message", "차례가 아니다"),
            ToolFailureText.askUser("not_your_turn"));
        when(pageTools.open(eq(caller), anyString())).thenReturn(refusal);

        assertThat(tool.notify(caller, null, "https://login.coupang.com/login/login.pang")).isSameAs(refusal);
        verify(requests, never()).requestLoginAt(any(), anyLong(), anyString(), anyString(), any(), anyBoolean());
    }


    private static LoginScreenCheck check(ScreenVerdict verdict) {
        return new LoginScreenCheck(verdict, "https://www.linkedin.com/login", true, "linkedin.com");
    }


    private static String text(Map<String, Object> result) {
        return String.valueOf(result.get("content"));
    }


    private static final String LOGIN_URL = "https://member.example-shop.com/login";
    private static final String ORDERS = "https://www.example-shop.com/my/orders";


    @Test
    @DisplayName("account 를 주면 로그인 주소보다 먼저 그 계정 화면을 열고, 판단이 로그인 화면이 아니라고 보면(이미 로그인) 카드 없이 already_logged_in 을 돌려준다")
    void accountAlreadyLoggedIn() {
        BrowserKey browserKey = caller.browserKey();
        when(pages.screenForLoginRequest(browserKey, 31L, 30L, "T1", true)).thenReturn(new LoginScreenCheck(ScreenVerdict.NOT_LOGIN, ORDERS, true, "example-shop.com"));

        Map<String, Object> result = tool.notify(caller, null, LOGIN_URL, ORDERS);

        assertThat(result.get("isError")).isEqualTo(false);
        assertThat(text(result)).contains("already_logged_in", "browser_page_read", "example-shop.com").doesNotContain("login_required");
        verify(pageTools).openAccount(caller, ORDERS);
        verify(pageTools, never()).open(caller, LOGIN_URL);
        verify(requests, never()).requestLoginAt(any(), anyLong(), anyString(), anyString(), any(), anyBoolean());
    }


    @Test
    @DisplayName("account 로 연 계정 화면이 로그인 화면으로 옮겨 가면 로그인 주소를 다시 열지 않고 그 화면에서 저장한 로그인부터 확인하고 안 되면 카드를 띄운다")
    void accountShowsLoginScreen() {
        BrowserKey browserKey = caller.browserKey();
        when(pages.screenForLoginRequest(browserKey, 31L, 30L, "T1", true)).thenReturn(new LoginScreenCheck(ScreenVerdict.LOGIN, LOGIN_URL, true, "example-shop.com"));
        when(requests.requestLoginAt(OWNER, 31L, "T1", "example-shop.com", "로그인해 주세요", false)).thenReturn(LoginCardResult.of(BrowserLoginRequests.REQUESTED));

        Map<String, Object> result = tool.notify(caller, "로그인해 주세요", LOGIN_URL, ORDERS);

        assertThat(text(result)).contains("login_required");
        verify(pageTools).openAccount(caller, ORDERS);
        verify(pageTools, never()).open(caller, LOGIN_URL);
    }


    @Test
    @DisplayName("판단이 사이트가 로그인을 막은 화면이면 지금 화면의 카드와 계정 화면의 카드 요청에 막힘을 함께 넘긴다")
    void passesSiteBlockToRequest() {
        when(pages.screenForLoginRequest(caller.browserKey(), 31L, 30L, "T1", true))
            .thenReturn(new LoginScreenCheck(ScreenVerdict.LOGIN, LOGIN_URL, true, "example-shop.com", true));
        when(requests.requestLogin(OWNER, 31L, "T1", null, true, true, false)).thenReturn(LoginCardResult.of(BrowserLoginRequests.REQUESTED));
        when(requests.requestLoginAt(OWNER, 31L, "T1", "example-shop.com", null, true)).thenReturn(LoginCardResult.of(BrowserLoginRequests.REQUESTED));

        assertThat(text(tool.notify(caller, null, null))).contains("login_required");
        assertThat(text(tool.notify(caller, null, LOGIN_URL, ORDERS))).contains("login_required");

        verify(requests).requestLogin(OWNER, 31L, "T1", null, true, true, false);
        verify(requests).requestLoginAt(OWNER, 31L, "T1", "example-shop.com", null, true);
    }


    @ParameterizedTest
    @EnumSource(value = ScreenVerdict.class, names = {"FAILED", "PAGE_ERROR"})
    @DisplayName("계정 화면 판단이 실패하거나 짐작한 계정 주소가 오류 페이지면 로그인 주소를 열어 진행하고, 다른 등록 도메인이나 http 인 account 는 열지 않는다")
    void accountFallsBackToLoginUrl(ScreenVerdict verdict) {
        BrowserKey browserKey = caller.browserKey();
        when(pages.screenForLoginRequest(browserKey, 31L, 30L, "T1", true)).thenReturn(new LoginScreenCheck(verdict, ORDERS, true, "example-shop.com"));
        when(requests.requestLoginAt(OWNER, 31L, "T1", "example-shop.com", null, false)).thenReturn(LoginCardResult.of(BrowserLoginRequests.REQUESTED));

        assertThat(text(tool.notify(caller, null, LOGIN_URL, ORDERS))).contains("login_required");
        verify(pageTools).open(caller, LOGIN_URL);

        tool.notify(caller, null, LOGIN_URL, "https://other.example.net/my/orders");
        tool.notify(caller, null, LOGIN_URL, "http://www.example-shop.com/my/orders");
        verify(pageTools, never()).openAccount(caller, "https://other.example.net/my/orders");
        verify(pageTools, never()).openAccount(caller, "http://www.example-shop.com/my/orders");
    }


    @Test
    @DisplayName("같은 실행과 사이트로 이미 띄운 카드가 있으면 account 를 주어도 계정 화면을 열지 않고 그 카드를 가리킨다")
    void accountSkippedWhenCardExists() {
        when(requests.existingAt(OWNER, 31L, "example-shop.com")).thenReturn(Optional.of(LoginCardResult.of(BrowserLoginRequests.REQUESTED)));

        assertThat(text(tool.notify(caller, null, LOGIN_URL, ORDERS))).contains("login_required");
        verify(pageTools, never()).open(any(), anyString());
    }


    @Test
    @DisplayName("브리핑 루트는 사람에게 카드를 띄우지 않는 길이라 account 를 무시하고 지금처럼 로그인 주소만 연다")
    void briefingIgnoresAccount() {
        BrowserScopeRoot root = mock(BrowserScopeRoot.class);
        when(root.briefing()).thenReturn(true);
        BriefingBrowserScope scope = mock(BriefingBrowserScope.class);
        when(scope.access(any())).thenReturn(new BrowserScopeAccess(null, root));
        McpBrowserLoginNeededTool briefing = new McpBrowserLoginNeededTool(control, access, tabs, pages, requests, toolSites, pageTools, scope, RESOURCES, new BrowserWorkPages(), new BrowserShownCodes(tabs, ownedSites, mock(BrowserPurchaseGrant.class)));
        BrowserKey browserKey = caller.browserKey();
        when(pages.screenForLoginRequest(browserKey, 31L, 30L, "T1", true)).thenReturn(new LoginScreenCheck(ScreenVerdict.LOGIN, LOGIN_URL, true, "example-shop.com"));

        briefing.notify(caller, null, LOGIN_URL, ORDERS);

        verify(pageTools).open(caller, LOGIN_URL);
        verify(pageTools, never()).openAccount(caller, ORDERS);
    }


    /** [이어 하기] 읽기 turn 의 루트다. 사람이 연 실행이고 브리핑이 아니다. */
    private McpBrowserLoginNeededTool resumed(BriefingBrowserScope scope, BrowserScopeRoot root) {
        caller = new McpCaller(OWNER, origin, mock(McpCallContext.class), false);
        when(access.turn(caller)).thenReturn(Optional.empty());
        when(pageTools.open(eq(caller), anyString())).thenReturn(McpToolService.success("{\"status\":\"ok\"}"));
        when(scope.access(any())).thenReturn(new BrowserScopeAccess(null, root));
        when(scope.beforeScreen(any(), any())).thenReturn(Optional.empty());
        when(scope.onPage(any(), any(), any(), any())).thenReturn(Optional.empty());
        return new McpBrowserLoginNeededTool(control, access, tabs, pages, requests, toolSites, pageTools, scope, RESOURCES, new BrowserWorkPages(), new BrowserShownCodes(tabs, ownedSites, mock(BrowserPurchaseGrant.class)));
    }


    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({"relogged, relogged", "refreshed, refreshed", "unattended, unconfirmed"})
    @DisplayName("쓴 결과를 확인하려는 화면이 로그인을 요구하면 저장한 로그인만 써 보고, 들어가지 못해도 카드를 띄우지 않고 확인하지 못했다고 알리게 한다")
    void checkOnlyNeverShowsCard(String relogin, String expected) {
        when(pages.screenForLoginRequest(caller.browserKey(), 31L, 30L, "T1", true)).thenReturn(check(ScreenVerdict.LOGIN));
        when(requests.reloginOnly(OWNER, 31L, "T1")).thenReturn(relogin);

        Map<String, Object> result = tool.checkOnly(caller);

        assertThat(result.get("isError")).isEqualTo(false);
        assertThat(text(result)).contains("\"status\":\"" + expected + "\"").doesNotContain("login_required");
        if (expected.equals("unconfirmed")) {
            assertThat(text(result)).contains("\"card\":false", "다시 부르거나 화면을 넘기지 않고", "다시 제출하지 않는다", "직접 볼 링크");
        }
        verify(requests).reloginOnly(OWNER, 31L, "T1");
        verifyNoCard();
    }


    @Test
    @DisplayName("브리핑의 [이어 하기] 는 사람이 연 실행이어도 로그인 주소를 받아 저장한 로그인부터 확인한다. 값 넣기를 받지 않는 실행이라 막으면 로그인하지 못한다")
    void resumedBriefingUsesLoginAddress() {
        String login = "https://www.linkedin.com/login";
        var resumed = resumed(mock(BriefingBrowserScope.class), mock(BrowserScopeRoot.class));
        when(requests.requestLoginAt(OWNER, 31L, "T1", "linkedin.com", null, false)).thenReturn(LoginCardResult.of(BrowserLoginRequests.RELOGGED));

        assertThat(text(resumed.notify(caller, null, login))).contains("relogged").doesNotContain("read_login_page");
        verify(pageTools).open(caller, login);
    }


    @Test
    @DisplayName("확인하려는 화면이 로그인 화면이 아니면 저장한 로그인을 쓰지 않고 다시 읽게 하고, 볼 수 없는 화면이거나 다시 로그인이 오류로 끝나면 확인하지 못했다고 한다")
    void checkOnlyWithoutLoginScreen() {
        when(pages.screenForLoginRequest(caller.browserKey(), 31L, 30L, "T1", true))
            .thenReturn(check(ScreenVerdict.NOT_LOGIN), check(ScreenVerdict.UNREADABLE), check(ScreenVerdict.NOT_HTTPS), check(ScreenVerdict.LOGIN));
        when(requests.reloginOnly(OWNER, 31L, "T1")).thenThrow(new IllegalStateException("unreachable"));

        assertThat(text(tool.checkOnly(caller))).contains("not_login");
        assertThat(text(tool.checkOnly(caller))).contains("unconfirmed");
        assertThat(text(tool.checkOnly(caller))).contains("unconfirmed");
        verify(requests, never()).reloginOnly(any(), anyLong(), anyString());
        assertThat(text(tool.checkOnly(caller))).contains("unconfirmed").doesNotContain("browser_handoff");
        verifyNoCard();
    }


    @Test
    @DisplayName("브리핑의 [이어 하기] 가 주소 없이 불러도 이번에 연 화면인지와 맡은 사이트의 화면인지를 먼저 보고, 아니면 카드를 띄우지 않는다")
    void resumedBriefingChecksScopeWithoutAddress() {
        BriefingBrowserScope scope = mock(BriefingBrowserScope.class);
        BrowserScopeRoot root = mock(BrowserScopeRoot.class);
        var resumed = resumed(scope, root);
        when(scope.beforeScreen(root, caller.browserKey())).thenReturn(Optional.of(McpToolService.success("{\"status\":\"not_opened_here\"}")), Optional.empty());
        when(scope.onPage(root, caller, "T1", "www.linkedin.com")).thenReturn(Optional.of(McpToolService.success("{\"status\":\"outside_service\"}")));

        assertThat(text(resumed.notify(caller, null, null))).contains("not_opened_here");
        assertThat(text(resumed.notify(caller, null, null))).contains("outside_service");
        verify(requests, never()).requestAssistantLogin(any(), anyLong(), anyString(), any());
        verify(requests, never()).requestLogin(any(), anyLong(), anyString(), any(), anyBoolean(), anyBoolean(), anyBoolean());
    }


    @Test
    @DisplayName("보통 대화에서 로그인 주소를 주면 화면을 열지 않고, 사용자에게 알리고 멈추는 대신 화면을 읽어 저장한 값을 먼저 넣으라고 안내한다")
    void conversationAddressPointsToSavedValues() {
        caller = new McpCaller(OWNER, origin, mock(McpCallContext.class), false);
        when(access.turn(caller)).thenReturn(Optional.empty());

        assertThat(text(tool.notify(caller, null, "https://www.linkedin.com/login")))
            .containsSubsequence("read_login_page", "browser_page_open", "browser_page_read", "browser_secret_fill", "url 없이 browser_login_needed")
            .doesNotContain("바로 알린다");
        verify(pageTools, never()).open(any(), anyString());
    }


    @Test
    @DisplayName("사이트가 로그인을 막은 화면이거나 이 화면의 로그인 카드가 이미 닫혔으면 저장한 로그인을 써 보지 않고 확인하지 못했다고 한다")
    void checkOnlyStopsWhenBlockedOrCardClosed() {
        when(pages.screenForLoginRequest(caller.browserKey(), 31L, 30L, "T1", true))
            .thenReturn(new LoginScreenCheck(ScreenVerdict.LOGIN, "https://www.linkedin.com/login", true, "linkedin.com", true));
        assertThat(text(tool.checkOnly(caller))).contains("unconfirmed");

        when(requests.existing(OWNER, 31L, "T1")).thenReturn(Optional.of(LoginCardResult.of(BrowserLoginRequests.CLOSED)));
        assertThat(text(tool.checkOnly(caller))).contains("unconfirmed").doesNotContain("login_required");

        verify(requests, never()).reloginOnly(any(), anyLong(), anyString());
        verifyNoCard();
    }


    @Test
    @DisplayName("확인하려는 화면이 이 실행이 볼 수 있는 탭이 아니면 저장한 로그인을 쓰지 않는다")
    void checkOnlyStaysOnOwnTab() {
        when(tabs.list(eq(caller.browserKey()), any())).thenReturn(new BrowserTabs(true, List.of()));

        assertThat(text(tool.checkOnly(caller))).contains("page_changed");

        verify(requests, never()).reloginOnly(any(), anyLong(), anyString());
        verifyNoCard();
    }


    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({"relogged, relogged", "unattended, unconfirmed"})
    @DisplayName("사람이 연 대화에서도 쓴 결과를 확인만 할 때는 저장한 로그인만 써 보고 로그인 카드를 띄우지 않는다")
    void checkOnlyNeverShowsCardInConversation(String relogin, String expected) {
        caller = new McpCaller(OWNER, origin, mock(McpCallContext.class), false);
        when(access.turn(caller)).thenReturn(Optional.empty());
        when(pages.screenForLoginRequest(caller.browserKey(), 31L, 30L, "T1", true)).thenReturn(check(ScreenVerdict.LOGIN));
        when(requests.reloginOnly(OWNER, 31L, "T1")).thenReturn(relogin);

        assertThat(text(tool.checkOnly(caller))).contains("\"status\":\"" + expected + "\"").doesNotContain("login_required");

        verify(requests).reloginOnly(OWNER, 31L, "T1");
        verifyNoCard();
    }


    private void verifyNoCard() {
        verify(requests, never()).requestAssistantLogin(any(), anyLong(), anyString(), any());
        verify(requests, never()).requestLogin(any(), anyLong(), anyString(), any(), anyBoolean(), anyBoolean(), anyBoolean());
        verify(requests, never()).requestLoginAt(any(), anyLong(), anyString(), anyString(), any(), anyBoolean());
        verify(pageTools, never()).open(any(), anyString());
    }


    @Test
    @DisplayName("브리핑이 연 화면이 사이트의 오류 페이지면 저장한 로그인을 시도하지 않고, 그 서비스를 로그인 필요로 기록하지 않는다")
    void briefingErrorPageIsNotLoginRequired() {
        BrowserScopeRoot root = mock(BrowserScopeRoot.class);
        when(root.briefing()).thenReturn(true);
        BriefingBrowserScope scope = mock(BriefingBrowserScope.class);
        when(scope.access(any())).thenReturn(new BrowserScopeAccess(null, root));
        McpBrowserLoginNeededTool briefing = new McpBrowserLoginNeededTool(control, access, tabs, pages, requests, toolSites, pageTools, scope, RESOURCES, new BrowserWorkPages(), new BrowserShownCodes(tabs, ownedSites, mock(BrowserPurchaseGrant.class)));
        when(pages.screenForLoginRequest(caller.browserKey(), 31L, 30L, "T1", true))
            .thenReturn(new LoginScreenCheck(ScreenVerdict.PAGE_ERROR, LOGIN_URL, true, "example-shop.com"));

        assertThat(text(briefing.notify(caller, null, LOGIN_URL))).contains("page_error");

        verify(requests, never()).reloginOnly(any(), anyLong(), anyString());
        verify(scope, never()).loginRequired(any());
    }


    @Test
    @DisplayName("계정 화면이 로그인 화면이었는데 저장한 로그인 확인 중 이미 로그인으로 나오면 카드 없이 already_logged_in 이다")
    void accountLoginScreenTurnsOutLoggedIn() {
        BrowserKey browserKey = caller.browserKey();
        when(pages.screenForLoginRequest(browserKey, 31L, 30L, "T1", true)).thenReturn(new LoginScreenCheck(ScreenVerdict.LOGIN, LOGIN_URL, true, "example-shop.com"));
        when(requests.requestLoginAt(OWNER, 31L, "T1", "example-shop.com", null, false)).thenReturn(LoginCardResult.of(BrowserLoginRequests.NOT_LOGIN));

        assertThat(text(tool.notify(caller, null, LOGIN_URL, ORDERS))).contains("already_logged_in").doesNotContain("login_required");
        verify(pageTools, never()).open(caller, LOGIN_URL);
    }


    @Test
    @DisplayName("계정 화면을 열다 앞 화면의 응답을 기다리게 되면 로그인 주소를 이어 열지 않고 그 상태를 그대로 돌려준다")
    void accountOpenWaitingStops() {
        when(pageTools.openAccount(caller, ORDERS))
            .thenReturn(McpToolService.waiting(Map.of("status", "page_waiting"), ToolFailureText.alternative("page_waiting", "다시 읽는다")));

        assertThat(text(tool.notify(caller, null, LOGIN_URL, ORDERS))).contains("page_waiting");

        verify(pageTools, never()).open(caller, LOGIN_URL);
        verify(requests, never()).requestLoginAt(any(), anyLong(), anyString(), anyString(), any(), anyBoolean());
    }


    @Test
    @DisplayName("계정 화면 열기가 실패했거나 주소가 유효하지 않으면 로그인 주소로 이어 간다")
    void accountOpenFailureFallsBack() {
        when(requests.requestLoginAt(OWNER, 31L, "T1", "example-shop.com", null, false)).thenReturn(LoginCardResult.of(BrowserLoginRequests.REQUESTED));
        when(pageTools.openAccount(caller, ORDERS)).thenReturn(McpToolService.jsonFailure(Map.of("status", "blocked"), ToolFailureText.askUser("blocked")));

        assertThat(text(tool.notify(caller, null, LOGIN_URL, ORDERS))).contains("login_required");
        assertThat(text(tool.notify(caller, null, LOGIN_URL, "javascript:alert(1)"))).contains("login_required");
        assertThat(text(tool.notify(caller, null, LOGIN_URL, "https://www.example-shop.com/my/orders?q=a|b"))).contains("login_required");

        verify(pageTools, times(3)).open(caller, LOGIN_URL);
        verify(pageTools, never()).openAccount(caller, "javascript:alert(1)");
        verify(pages, never()).screen(any(), anyLong(), anyLong(), anyString(), anyBoolean());
    }


    @ParameterizedTest
    @ValueSource(strings = {"human_held", "not_your_turn", "given_back"})
    @DisplayName("계정 화면을 여는 도중 사람이 카드로 화면을 써 멈춘 답은 버리지 않고 그대로 돌려주며 로그인 주소를 열지 않는다")
    void takenWhileOpeningAccountStops(String status) {
        var stopped = McpToolService.jsonFailure(Map.of("status", status), ToolFailureText.alternative(status, "멈춘다"));
        when(pageTools.openAccount(caller, ORDERS)).thenReturn(stopped);

        assertThat(tool.notify(caller, null, LOGIN_URL, ORDERS)).isSameAs(stopped);
        verify(pageTools, never()).open(caller, LOGIN_URL);
        verifyNoInteractions(pages);
    }


    @Test
    @DisplayName("계정이나 로그인 주소 열기가 대기 중이면 그 안내를 전달하고 지금 화면을 판단하거나 카드를 만들지 않는다")
    void pendingOpenDoesNotAskForLogin() {
        var pending = McpToolService.success("{\"status\":\"browser_capacity\",\"remaining_attempts\":1,\"next\":\"다음 방법: 기다린다\"}");
        when(pageTools.openAccount(caller, ORDERS)).thenReturn(pending);
        when(pageTools.open(caller, LOGIN_URL)).thenReturn(pending);

        assertThat(tool.notify(caller, null, LOGIN_URL, ORDERS)).isSameAs(pending);
        verify(pageTools, never()).open(caller, LOGIN_URL);
        assertThat(tool.notify(caller, null, LOGIN_URL)).isSameAs(pending);
        verifyNoInteractions(pages);
        verify(requests, never()).requestLoginAt(any(), anyLong(), anyString(), anyString(), any(), anyBoolean());
    }


    @Test
    @DisplayName("계정 화면이 다른 등록 도메인으로 옮겨 간 뒤 로그인 화면이 아니라고 나오면 이미 로그인으로 보지 않고 로그인 주소로 되돌린다")
    void accountMovedToOtherSiteFallsBack() {
        BrowserKey browserKey = caller.browserKey();
        when(pages.screenForLoginRequest(browserKey, 31L, 30L, "T1", true)).thenReturn(new LoginScreenCheck(ScreenVerdict.NOT_LOGIN, "https://sso.other.example/", true, "other.example"));
        when(requests.requestLoginAt(OWNER, 31L, "T1", "example-shop.com", null, false)).thenReturn(LoginCardResult.of(BrowserLoginRequests.REQUESTED));

        assertThat(text(tool.notify(caller, null, LOGIN_URL, ORDERS))).contains("login_required").doesNotContain("already_logged_in");
        verify(pageTools).open(caller, LOGIN_URL);
    }


    @Test
    @DisplayName("로그인 주소가 URI 로 읽지 못하는 글자를 담으면 사용 불가가 아니라 invalid_url 로 알린다")
    void unreadableLoginUrlIsInvalid() {
        assertThat(text(tool.notify(caller, null, "https://member.example-shop.com/login?x=a|b", ORDERS))).contains("invalid_url");
        verify(pageTools, never()).open(any(), anyString());
    }


    @Test
    @DisplayName("로그인 카드 요청이 일시 실패하면 모델에 한 번만 다시 요청하도록 안내한다")
    void retriesCardOnce() {
        BrowserKey browserKey = caller.browserKey();
        when(pages.screenForLoginRequest(browserKey, 31L, 30L, "T1", true)).thenReturn(check(ScreenVerdict.LOGIN));
        when(requests.requestLogin(OWNER, 31L, "T1", null, true, false, false)).thenThrow(new IllegalStateException("private-data"));

        assertThat(text(tool.notify(caller, null, null))).contains("remaining_attempts").doesNotContain("private-data");
        assertThat(text(tool.notify(caller, null, null))).contains("retry_exhausted");
    }


    @Test
    @DisplayName("로그인 화면이 아니고 입구도 고르지 못했으면 카드 대신 비서가 직접 입구를 눌러 들어간 뒤 다시 부르라고 답한다")
    void notOpenedTellsAssistantToEnter() {
        when(pages.screenForLoginRequest(caller.browserKey(), 31L, 30L, "T1", true)).thenReturn(check(ScreenVerdict.NOT_OPENED));

        assertThat(text(tool.notify(caller, null, null))).contains("not_login_screen", "browser_page_click", "다시 부른다", "사용자에게 맡기지 않는다")
            .doesNotContain("login_required");
        verify(requests, never()).requestLogin(any(), anyLong(), anyString(), any(), anyBoolean(), anyBoolean(), anyBoolean());
    }


    @Test
    @DisplayName("서버가 입구를 누르고도 로그인 화면에 들어가지 못했으면 login_required 가 아니라 not_login_screen 이다")
    void notEnteredIsNotLoginRequired() {
        when(pages.screenForLoginRequest(caller.browserKey(), 31L, 30L, "T1", true)).thenReturn(check(ScreenVerdict.LOGIN));
        when(requests.requestLogin(OWNER, 31L, "T1", null, true, false, false)).thenReturn(LoginCardResult.of(BrowserLoginRequests.NOT_OPENED));

        assertThat(text(tool.notify(caller, null, null))).contains("not_login_screen").doesNotContain("login_required");
    }


    @Test
    @DisplayName("첫 판단이 로그인 입구만 있는 화면이라고 보았으면 그 답을 카드 요청까지 넘겨, 그사이 광고가 바뀌어도 서버가 입구를 누르게 한다")
    void entranceIsPassedToCardRequest() {
        when(pages.screenForLoginRequest(caller.browserKey(), 31L, 30L, "T1", true))
            .thenReturn(new LoginScreenCheck(ScreenVerdict.LOGIN, "https://www.linkedin.com/", true, "linkedin.com", false, true));
        when(requests.requestLogin(OWNER, 31L, "T1", null, true, false, true)).thenReturn(LoginCardResult.of(BrowserLoginRequests.REQUESTED));

        assertThat(text(tool.notify(caller, null, null))).contains("login_required");

        verify(requests).requestLogin(OWNER, 31L, "T1", null, true, false, true);
    }
}
