package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.mcp.browser.application.dto.LoginTouchDecision;
import com.bifos.assistant.mcp.browser.application.dto.LoginTouch;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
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

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.BrowserTabs;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.application.dto.LoginScreenCheck;
import com.bifos.assistant.browser.login.config.SavedLoginProperties;
import com.bifos.assistant.browser.login.domain.type.ScreenVerdict;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** 로그인 화면에서 비서의 화면 조작을 거절하는지 본다(docs/features/browser/in-chat-login/design.md 의 「PR9 비서 도구 거절」, 스펙 REQ31). */
class LoginScreenGuardTest {
    private static final McpBrowserTabDefinitions RESOURCES = new McpBrowserTabDefinitions();

    private final LoginPages pages = mock(LoginPages.class);
    private final BrowserLoginRequests requests = mock(BrowserLoginRequests.class);
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final LoginScreenGuard guard = new LoginScreenGuard(pages, requests, tabs, new SavedLoginProperties(true, true), RESOURCES);
    private final McpCaller caller = mock(McpCaller.class);


    @BeforeEach
    void setUp() {
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(31L);
        when(origin.treeRootId()).thenReturn(30L);
        when(caller.user()).thenReturn(new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER));
        when(caller.originExecution()).thenReturn(origin);
        BrowserKey browserKey = caller.browserKey();
        when(tabs.list(eq(browserKey), any())).thenReturn(new BrowserTabs(true, List.of(new CdpTarget("T1", "화면", "https://login.example.com/"),
            new CdpTarget("T2", "화면", "https://news.example.com/"))));
    }


    @Test
    @DisplayName("열린 로그인 넘기기의 멈춘 탭은 판단을 부르지 않고 login_screen 으로 거절하고 알림 도구로 가라고 한다")
    void waitingTabRefusedWithoutJudge() {
        when(requests.waiting(7L, "T1")).thenReturn(true);

        Map<String, Object> refused = guard.refusal(caller, "T1").orElseThrow();

        assertThat(text(refused)).contains("login_screen", "browser_login_needed");
        verify(pages, never()).screen(any(), anyLong(), anyLong(), anyString(), anyBoolean(), any());
    }


    @Test
    @DisplayName("로그인 카드를 기다리는 탭은 글 칸의 값 읽기를 판단에 보내지 않는다")
    void withholdsFieldsWhileWaitingForLogin() {
        when(requests.waiting(7L, "T1")).thenReturn(true);
        var screen = new ScreenRead("T1", PageRead.failed(PageReadStatus.UNKNOWN_TAB), null);

        assertThat(guard.readableFields(caller, screen)).isEmpty();
        verifyNoInteractions(pages);
    }


    @Test
    @DisplayName("판단이 로그인 화면이라 하면 거절하고, 아니라 하면 조작을 받으며, 판단은 루트 실행으로 세고 https 가 아닌 화면도 본다")
    void judgedScreen() {
        BrowserKey browserKey = caller.browserKey();
        when(pages.screen(browserKey, 31L, 30L, "T1", false, List.of())).thenReturn(check(ScreenVerdict.LOGIN));
        when(pages.screen(browserKey, 31L, 30L, "T2", false, List.of())).thenReturn(check(ScreenVerdict.NOT_LOGIN));

        assertThat(text(guard.refusal(caller, "T1").orElseThrow())).contains("login_screen", "간편 로그인 단추");
        assertThat(guard.refusal(caller, "T2")).isEmpty();
    }


    @Test
    @DisplayName("간편인증 카드 도구가 켜져 있으면 로그인 화면 거절이 간편인증 화면에서는 탭이나 앱 단추를 누르지 말고 간편인증 카드 도구를 부르라고 알린다. 빠지면 비서가 거절만 받고 간편인증 카드를 띄우지 못한다")
    void loginRefusalRoutesSimpleAuth() {
        BrowserKey browserKey = caller.browserKey();
        when(pages.screen(browserKey, 31L, 30L, "T1", false, List.of("e3"))).thenReturn(check(ScreenVerdict.LOGIN));

        String refused = text(guard.refusal(caller, "T1", List.of("e3")).orElseThrow());

        assertThat(refused).contains("login_screen", "browser_login_needed 대신 browser_simple_auth_request 를 부른다", "탭이나 앱 단추를 더 누르지 말고",
            "entry", "다음 방법: 간편인증 화면이면 browser_simple_auth_request 로");
    }


    @Test
    @DisplayName("앱에 넣을 코드가 보이는 화면에서도 판단이 고른 확인과 새 코드 단추만 받고, 간편 로그인과 로그인 제출은 거절한다. 로그인 화면이 아니면 본인 인증으로 넘기지 않고 받는다")
    void codeScreenClickIsJudged() {
        BrowserKey browserKey = caller.browserKey();
        when(pages.screen(browserKey, 31L, 30L, "T1", false, List.of("e5")))
            .thenReturn(new LoginScreenCheck(ScreenVerdict.LOGIN, "https://login.example.com/", true, "example.com", false, false, false, true));
        when(pages.screen(browserKey, 31L, 30L, "T1", false, List.of("e6"))).thenReturn(check(ScreenVerdict.LOGIN));
        when(pages.screen(browserKey, 31L, 30L, "T1", false, List.of("e7"))).thenReturn(check(ScreenVerdict.NOT_LOGIN));
        when(pages.screen(browserKey, 31L, 30L, "T1", false, List.of("e8"))).thenReturn(check(ScreenVerdict.FAILED));

        assertThat(guard.check(caller, "T1", List.of("e5"), LoginTouch.CODE_PRESS)).as("확인").isEqualTo(LoginTouchDecision.LOGIN_PRESS);
        assertThat(text(guard.check(caller, "T1", List.of("e6"), LoginTouch.CODE_PRESS).refused())).as("고르지 않은 단추").contains("login_screen");
        assertThat(guard.check(caller, "T1", List.of("e7"), LoginTouch.CODE_PRESS)).as("로그인 화면이 아님").isEqualTo(LoginTouchDecision.LOGIN_PRESS);
        assertThat(text(guard.check(caller, "T1", List.of("e8"), LoginTouch.CODE_PRESS).refused())).as("판단 실패").contains("login_check_failed");

        when(requests.waiting(7L, "T1")).thenReturn(true);
        assertThat(text(guard.check(caller, "T1", List.of("e5"), LoginTouch.CODE_PRESS).refused())).as("카드가 기다리는 탭").contains("login_screen");
    }


    @Test
    @DisplayName("로그인 화면에서 판단이 고른 방법 탭 하나를 누르기만 하면 받고, 고르지 않은 단추나 글자 넣기, 로그인 카드가 기다리는 탭이면 거절하며 다음에 할 일을 알린다")
    void judgedWayTabPressAllowed() {
        BrowserKey browserKey = caller.browserKey();
        when(pages.screen(browserKey, 31L, 30L, "T1", false, List.of("e5")))
            .thenReturn(new LoginScreenCheck(ScreenVerdict.LOGIN, "https://login.example.com/", true, "example.com", false, false, false, true));
        when(pages.screen(browserKey, 31L, 30L, "T1", false, List.of("e6"))).thenReturn(check(ScreenVerdict.LOGIN));

        assertThat(guard.check(caller, "T1", List.of("e5"), LoginTouch.PRESS)).isEqualTo(LoginTouchDecision.LOGIN_PRESS);
        assertThat(text(guard.check(caller, "T1", List.of("e5"), LoginTouch.CHANGE).refused())).as("글자 넣기").contains("login_screen");
        assertThat(text(guard.check(caller, "T1", List.of("e6"), LoginTouch.PRESS).refused())).as("고르지 않은 단추")
            .contains("login_screen", "한 번에 하나씩", "browser_login_needed");

        when(requests.waiting(7L, "T1")).thenReturn(true);
        assertThat(text(guard.check(caller, "T1", List.of("e5"), LoginTouch.PRESS).refused())).as("카드가 기다리는 탭").contains("login_screen");
    }


    @ParameterizedTest
    @EnumSource(value = ScreenVerdict.class, names = {"FAILED", "UNREADABLE", "LIMIT"})
    @DisplayName("화면을 판단하지 못하면 방법 탭 누르기도 거절한다")
    void unjudgedPressRefused(ScreenVerdict verdict) {
        when(pages.screen(caller.browserKey(), 31L, 30L, "T1", false, List.of("e5"))).thenReturn(check(verdict));

        assertThat(text(guard.check(caller, "T1", List.of("e5"), LoginTouch.PRESS).refused())).contains("login_check_");
    }


    @Test
    @DisplayName("간편인증 카드 도구를 꺼 두면 로그인 화면 거절이 없는 도구를 가리키지 않고 로그인 알림 도구로만 안내한다")
    void loginRefusalWithoutSimpleAuth() {
        LoginScreenGuard off = new LoginScreenGuard(pages, requests, tabs, new SavedLoginProperties(true, false), RESOURCES);
        when(requests.waiting(7L, "T1")).thenReturn(true);

        assertThat(text(off.refusal(caller, "T1").orElseThrow())).contains("login_screen", "browser_login_needed")
            .doesNotContain("browser_simple_auth_request");
    }


    @Test
    @DisplayName("조작이 노리는 요소 번호를 판단 입력에 꼭 담게 넘긴다")
    void passesTargetRefs() {
        BrowserKey browserKey = caller.browserKey();
        when(pages.screen(browserKey, 31L, 30L, "T1", false, List.of("e7"))).thenReturn(check(ScreenVerdict.LOGIN));

        assertThat(guard.refusal(caller, "T1", List.of("e7"))).isPresent();

        verify(pages).screen(browserKey, 31L, 30L, "T1", false, List.of("e7"));
    }


    @Test
    @DisplayName("이 실행의 탭 목록에 없는 탭(다른 작업, 지킬 탭, 닫힌 탭)은 화면을 판단에 보내지 않고 도구가 그 까닭을 알리게 둔다")
    void unlistedTabNeverJudged() {
        assertThat(guard.refusal(caller, "GONE")).isEmpty();
        verify(pages, never()).screen(any(), anyLong(), anyLong(), anyString(), anyBoolean(), any());
    }


    @Test
    @DisplayName("탭 목록을 읽지 못하면 판단에 보내지 않고 login_check_failed 로 거절한다")
    void listFailureRefusesWithoutJudge() {
        BrowserKey browserKey = caller.browserKey();
        when(tabs.list(eq(browserKey), any())).thenThrow(new IllegalStateException("cdp"));

        assertThat(text(guard.refusal(caller, "T1").orElseThrow())).contains("login_check_failed");
        verify(pages, never()).screen(any(), anyLong(), anyLong(), anyString(), anyBoolean(), any());
    }


    @Test
    @DisplayName("판단 입구가 공개 웹이 아닌 주소라 판단에 보내지 않았으면 거절하지 않고 도구가 non_public_address 를 알리게 둔다")
    void nonPublicAddressLeftToTool() {
        BrowserKey browserKey = caller.browserKey();
        when(pages.screen(browserKey, 31L, 30L, "T1", false, List.of())).thenReturn(new LoginScreenCheck(ScreenVerdict.BLOCKED, "", false, ""));

        assertThat(guard.refusal(caller, "T1")).isEmpty();
    }


    @ParameterizedTest
    @EnumSource(value = ScreenVerdict.class, names = {"FAILED", "UNREADABLE"})
    @DisplayName("판단이 실패하거나 화면을 읽지 못하면 조작하지 않는 쪽으로 login_check_failed 를 주고 잠시 뒤 다시 하라고 한다")
    void failClosed(ScreenVerdict verdict) {
        BrowserKey browserKey = caller.browserKey();
        when(pages.screen(browserKey, 31L, 30L, "T1", false, List.of())).thenReturn(check(verdict));

        assertThat(text(guard.refusal(caller, "T1").orElseThrow())).contains("login_check_failed", "잠시 뒤 다시");
    }


    @Test
    @DisplayName("한 실행의 판단 상한에 닿으면 login_check_limit 이고, 다시 해도 같으니 알림 도구나 사람에게 넘기라고 한다")
    void limitReached() {
        BrowserKey browserKey = caller.browserKey();
        when(pages.screen(browserKey, 31L, 30L, "T1", false, List.of())).thenReturn(check(ScreenVerdict.LIMIT));

        assertThat(text(guard.refusal(caller, "T1").orElseThrow())).contains("login_check_limit", "다시 해도 같다").doesNotContain("잠시 뒤");
    }


    @Test
    @DisplayName("OAuth 승인 요청 주소는 열지 않고, 보통 주소는 받는다")
    void oauthAddress() {
        assertThat(LoginScreenGuard.oauth("https://accounts.example.com/authorize?client_id=a&response_type=code", RESOURCES)).hasValueSatisfying(
            refused -> assertThat(text(refused)).contains("login_screen", "승인 주소"));
        assertThat(LoginScreenGuard.oauth("https://shop.example.com/login?next=/cart", RESOURCES)).isEmpty();
    }


    private static LoginScreenCheck check(ScreenVerdict verdict) {
        return new LoginScreenCheck(verdict, "https://login.example.com/", true, "example.com");
    }


    private static String text(Map<String, Object> result) {
        assertThat(result.get("isError")).isEqualTo(true);
        return String.valueOf(result.get("content"));
    }
}
