package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.application.dto.LoginScreenCheck;
import com.bifos.assistant.browser.login.domain.type.ScreenVerdict;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.dto.SimpleAuthEntryChecked;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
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
 * 간편인증 도구가 여는 항목 요청을 받기 전의 경계를 본다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」 의 「여는 항목 요청」, 설계
 * DECISION14). 화면 읽기와 로그인 화면 판단은 대역이다.
 */
@DisplayName("간편인증 여는 항목 확인")
class SimpleAuthEntryCheckTest {

    private static final String TAB = "T1";

    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final BrowserOwnedSites ownedSites = mock(BrowserOwnedSites.class);
    private final LoginPages pages = mock(LoginPages.class);
    private final BrowserPurchaseGrant purchase = mock(BrowserPurchaseGrant.class);
    private final SimpleAuthEntryCheck check = new SimpleAuthEntryCheck(tabs, ownedSites, pages, purchase);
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
        BrowserKey browserKey = caller.browserKey();
        when(tabs.readLeavingAlerts(eq(browserKey), any(), any())).thenReturn(new ScreenRead(TAB, read, null));
    }


    private void verdict(ScreenVerdict verdict) {
        BrowserKey browserKey = caller.browserKey();
        when(pages.screen(browserKey, 31L, 30L, TAB, false, List.of("e2")))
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
    @DisplayName("로그인 화면의 로그인 방식 항목(목적지가 공개 웹 주소가 아니라 사람만 누르게 표시된 링크)은 받는다")
    void allowsBlockedLinkOnLoginScreen() {
        screen(element("link", "간편인증", Map.of("human_only", true, "reason", "blocked")));

        assertThat(check.check(caller, TAB, "e2").refusal()).isEmpty();
        verify(purchase).guard(eq(caller), any());
    }


    @Test
    @DisplayName("받은 항목은 서버가 대신 누를 때 넘길 읽은 화면과 대상 줄, 사이트(등록 도메인)를 담고, 누른 뒤의 주소를 볼 경계는 같은 사이트의 승인 주소가 아닌 주소만 받는다")
    void carriesWhatThePressSends() {
        screen(element("link", "간편인증", Map.of("human_only", true, "reason", "blocked")));

        SimpleAuthEntryChecked checked = check.check(caller, TAB, "e2");

        assertThat(checked.seen().tabId()).isEqualTo(TAB);
        assertThat(checked.ref()).isEqualTo("e2");
        assertThat(checked.target()).isEqualTo(new BrowserScreenLink.ActTarget("e2", "link", "간편인증", true, "", null));
        assertThat(checked.site()).isEqualTo("example.com");
        assertThat(checked.inside().test("https://www.example.com/login/simple")).isTrue();
        assertThat(checked.inside().test("https://id.example.com/simple")).as("같은 등록 도메인의 다른 호스트").isTrue();
        assertThat(checked.inside().test("https://accounts.example.net/login")).as("다른 사이트").isFalse();
        assertThat(checked.inside().test("https://www.example.com/authorize?client_id=a&response_type=code")).as("승인 주소").isFalse();
        assertThat(checked.inside().test("about:blank")).as("공개 웹 주소가 아님").isFalse();
        when(ownedSites.owns(caller)).thenReturn(url -> true);
        assertThat(check.check(caller, TAB, "e2").inside().test("https://www.example.com/login/simple")).as("플러그인이 맡는 주소").isFalse();
    }


    @Test
    @DisplayName("글자 칸과 고를 칸은 로그인 화면이어도 받지 않는다")
    void refusesTypingElements() {
        screen(element("input", "이름", Map.of("input_type", "text")));
        assertThat(text(check.check(caller, TAB, "e2").refusal().orElseThrow())).contains("글자 칸");

        screen(element("select", "통신사", Map.of()));
        assertThat(check.check(caller, TAB, "e2").refusal()).isPresent();
    }


    @Test
    @DisplayName("사람이 카드로 브라우저를 쓰고 있으면 일반 거절로 바꾸지 않고 그 오류를 그대로 던져 도구가 까닭을 알리게 한다")
    void rethrowsHumanHeld() {
        BrowserKey browserKey = caller.browserKey();
        when(tabs.readLeavingAlerts(eq(browserKey), any(), any())).thenThrow(new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "held"));

        assertThatThrownBy(() -> check.check(caller, TAB, "e2")).isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("같은 사이트의 단추와 같은 사이트로 가는 링크는 로그인 화면이면 받는다")
    void allowsSameSiteElementsOnLoginScreen() {
        screen(element("link", "간편인증", Map.of("free_click", true, PageRead.HREF, "https://www.example.com/login/simple")));
        assertThat(check.check(caller, TAB, "e2").refusal()).isEmpty();

        screen(element("button", "간편인증", Map.of()));
        assertThat(check.check(caller, TAB, "e2").refusal()).isEmpty();
    }


    @Test
    @DisplayName("결제나 금융 제출, 비밀 칸처럼 사람만 할 요소는 로그인 화면인지 판단하지 않고 받지 않는다")
    void refusesHumanOnlyElements() {
        for (String reason : List.of("payment", "secret", "unclear")) {
            screen(element("button", "구매하기", Map.of("human_only", true, "reason", reason)));

            assertThat(text(check.check(caller, TAB, "e2").refusal().orElseThrow())).contains(SimpleAuthEntryCheck.REFUSED, "사람만 할 요소");
        }
        verify(pages, never()).screen(any(), anyLong(), anyLong(), anyString(), anyBoolean(), any());
    }


    @Test
    @DisplayName("OAuth 승인 주소, 다른 사이트, 플러그인이 맡는 주소로 가는 링크는 받지 않는다")
    void refusesLinksLeavingTheSite() {
        screen(element("link", "카카오 로그인", Map.of("free_click", true, PageRead.HREF,
            "https://www.example.com/oauth/authorize?client_id=a&response_type=code")));
        assertThat(text(check.check(caller, TAB, "e2").refusal().orElseThrow())).contains("승인 주소");

        screen(element("link", "다른 곳", Map.of("free_click", true, PageRead.HREF, "https://accounts.example.net/login")));
        assertThat(text(check.check(caller, TAB, "e2").refusal().orElseThrow())).contains("다른 사이트");

        when(ownedSites.owns(caller)).thenReturn(url -> true);
        screen(element("link", "간편인증", Map.of("free_click", true, PageRead.HREF, "https://www.example.com/login/simple")));
        assertThat(check.check(caller, TAB, "e2").refusal()).isPresent();
    }


    @Test
    @DisplayName("로그인 화면이 아니거나 판단하지 못한 화면에서는 같은 사이트 단추도 받지 않는다")
    void refusesOutsideLoginScreen() {
        screen(element("button", "다음", Map.of()));

        for (ScreenVerdict verdict : List.of(ScreenVerdict.NOT_LOGIN, ScreenVerdict.FAILED, ScreenVerdict.LIMIT, ScreenVerdict.UNREADABLE)) {
            verdict(verdict);
            assertThat(text(check.check(caller, TAB, "e2").refusal().orElseThrow())).contains("로그인 화면이 아니라");
        }
    }


    @Test
    @DisplayName("지금 화면이 다른 탭이거나 요소가 없거나 플러그인이 맡는 화면이면 받지 않는다")
    void refusesWhenScreenDoesNotMatch() {
        PageRead read = new PageRead(PageReadStatus.OK, "www.example.com", "로그인", "", false, List.of(element("button", "간편인증", Map.of())), false, "");
        BrowserKey browserKey = caller.browserKey();
        when(tabs.readLeavingAlerts(eq(browserKey), any(), any())).thenReturn(new ScreenRead("T2", read, null));
        assertThat(check.check(caller, TAB, "e2").refusal()).isPresent();

        when(tabs.readLeavingAlerts(eq(browserKey), any(), any())).thenReturn(new ScreenRead(TAB, read, "plugin-a"));
        assertThat(check.check(caller, TAB, "e2").refusal()).isPresent();

        when(tabs.readLeavingAlerts(eq(browserKey), any(), any())).thenReturn(new ScreenRead(TAB, read, null));
        assertThat(check.check(caller, TAB, "e9").refusal()).isPresent();
    }
}
