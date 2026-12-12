package com.bifos.assistant.mcp.browser.application;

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

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.application.dto.LoginScreenCheck;
import com.bifos.assistant.browser.login.domain.type.ScreenVerdict;
import com.bifos.assistant.mcp.application.dto.McpCaller;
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

/**
 * 간편인증 도구가 여는 항목을 대신 누르기 전의 경계를 본다(docs/features/connectors/chat-service-connection/design.md 의 「여는 항목 누르기」, 설계
 * DECISION14). 화면 읽기와 로그인 화면 판단은 대역이다.
 */
@DisplayName("간편인증 여는 항목 확인")
class SimpleAuthEntryCheckTest {

    private static final String TAB = "T1";

    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final BrowserOwnedSites ownedSites = mock(BrowserOwnedSites.class);
    private final LoginPages pages = mock(LoginPages.class);
    private final SimpleAuthEntryCheck check = new SimpleAuthEntryCheck(tabs, ownedSites, pages);
    private final McpCaller caller = mock(McpCaller.class);


    @BeforeEach
    void setUp() {
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(31L);
        when(origin.treeRootId()).thenReturn(30L);
        when(caller.user()).thenReturn(new CurrentUser(7L, "u@example.com", "u", 1L, UserRole.MEMBER));
        when(caller.originExecution()).thenReturn(origin);
        when(ownedSites.sites(caller)).thenReturn(Optional.of(List.of()));
        when(ownedSites.owns(caller)).thenReturn(url -> false);
        verdict(ScreenVerdict.LOGIN);
    }


    private void screen(Map<String, Object> element) {
        PageRead read = new PageRead(PageReadStatus.OK, "www.example.com", "로그인", "", false, List.of(element), false, "");
        when(tabs.read(eq(7L), any(), any())).thenReturn(new ScreenRead(TAB, read, null));
    }


    private void verdict(ScreenVerdict verdict) {
        when(pages.screen(7L, 31L, 30L, TAB, false, List.of("e2")))
            .thenReturn(new LoginScreenCheck(verdict, "https://www.example.com/login", true, "example.com"));
    }


    private static Map<String, Object> element(String kind, String label, Map<String, Object> extra) {
        Map<String, Object> element = new LinkedHashMap<>(Map.of("ref", "e2", "kind", kind, "label", label));
        element.putAll(extra);
        return element;
    }


    private static String text(Map<String, Object> result) {
        assertThat(result.get("isError")).isEqualTo(true);
        return String.valueOf(result.get("content"));
    }


    @Test
    @DisplayName("로그인 화면의 로그인 방식 항목(목적지가 공개 웹 주소가 아니라 사람만 누르게 표시된 링크)은 누르게 둔다")
    void allowsBlockedLinkOnLoginScreen() {
        screen(element("link", "간편인증", Map.of("human_only", true, "reason", "blocked")));

        assertThat(check.refusal(caller, TAB, "e2")).isEmpty();
    }


    @Test
    @DisplayName("같은 사이트의 단추와 같은 사이트로 가는 링크는 로그인 화면이면 누르게 둔다")
    void allowsSameSiteElementsOnLoginScreen() {
        screen(element("link", "간편인증", Map.of("free_click", true, PageRead.HREF, "https://www.example.com/login/simple")));
        assertThat(check.refusal(caller, TAB, "e2")).isEmpty();

        screen(element("button", "간편인증", Map.of()));
        assertThat(check.refusal(caller, TAB, "e2")).isEmpty();
    }


    @Test
    @DisplayName("결제나 금융 제출, 계정처럼 사람만 할 요소는 로그인 화면인지 판단하지 않고 누르지 않는다")
    void refusesHumanOnlyElements() {
        for (String reason : List.of("payment", "financial_submit", "account", "delete", "secret", "unclear")) {
            screen(element("button", "구매하기", Map.of("human_only", true, "reason", reason)));

            assertThat(text(check.refusal(caller, TAB, "e2").orElseThrow())).contains(SimpleAuthEntryCheck.REFUSED, "사람만 할 요소");
        }
        verify(pages, never()).screen(anyLong(), anyLong(), anyLong(), anyString(), anyBoolean(), any());
    }


    @Test
    @DisplayName("OAuth 승인 주소, 다른 사이트, 플러그인이 맡는 주소로 가는 링크는 누르지 않는다")
    void refusesLinksLeavingTheSite() {
        screen(element("link", "카카오 로그인", Map.of("free_click", true, PageRead.HREF,
            "https://www.example.com/oauth/authorize?client_id=a&response_type=code")));
        assertThat(text(check.refusal(caller, TAB, "e2").orElseThrow())).contains("승인 주소");

        screen(element("link", "다른 곳", Map.of("free_click", true, PageRead.HREF, "https://accounts.example.net/login")));
        assertThat(text(check.refusal(caller, TAB, "e2").orElseThrow())).contains("다른 사이트");

        when(ownedSites.owns(caller)).thenReturn(url -> true);
        screen(element("link", "간편인증", Map.of("free_click", true, PageRead.HREF, "https://www.example.com/login/simple")));
        assertThat(check.refusal(caller, TAB, "e2")).isPresent();
    }


    @Test
    @DisplayName("로그인 화면이 아니거나 판단하지 못한 화면에서는 같은 사이트 단추도 누르지 않는다")
    void refusesOutsideLoginScreen() {
        screen(element("button", "다음", Map.of()));

        for (ScreenVerdict verdict : List.of(ScreenVerdict.NOT_LOGIN, ScreenVerdict.FAILED, ScreenVerdict.LIMIT, ScreenVerdict.UNREADABLE)) {
            verdict(verdict);
            assertThat(text(check.refusal(caller, TAB, "e2").orElseThrow())).contains("로그인 화면이 아니라");
        }
    }


    @Test
    @DisplayName("지금 화면이 다른 탭이거나 요소가 없거나 플러그인이 맡는 화면이면 누르지 않는다")
    void refusesWhenScreenDoesNotMatch() {
        PageRead read = new PageRead(PageReadStatus.OK, "www.example.com", "로그인", "", false, List.of(element("button", "간편인증", Map.of())), false, "");
        when(tabs.read(eq(7L), any(), any())).thenReturn(new ScreenRead("T2", read, null));
        assertThat(check.refusal(caller, TAB, "e2")).isPresent();

        when(tabs.read(eq(7L), any(), any())).thenReturn(new ScreenRead(TAB, read, "plugin-a"));
        assertThat(check.refusal(caller, TAB, "e2")).isPresent();

        when(tabs.read(eq(7L), any(), any())).thenReturn(new ScreenRead(TAB, read, null));
        assertThat(check.refusal(caller, TAB, "e9")).isPresent();
    }
}
