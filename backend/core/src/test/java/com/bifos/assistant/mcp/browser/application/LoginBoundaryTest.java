package com.bifos.assistant.mcp.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.BrowserTabs;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.simpleauth.application.HeldIdentities;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 비서가 로그인 화면을 직접 다룰 때 남긴 경계를 본다(docs/features/browser/assistant-login/design.md 의 「서버에 남긴 것」). */
@DisplayName("비서가 다루는 로그인 화면의 경계")
class LoginBoundaryTest {

    private static final McpBrowserTabDefinitions RESOURCES = new McpBrowserTabDefinitions();

    private final LoginPages pages = mock(LoginPages.class);
    private final BrowserLoginRequests requests = mock(BrowserLoginRequests.class);
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final HeldIdentities identities = mock(HeldIdentities.class);
    private final LoginBoundary boundary = new LoginBoundary(pages, requests, tabs, RESOURCES, identities);
    private final McpCaller caller = mock(McpCaller.class);


    @BeforeEach
    void setUp() {
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(31L);
        when(origin.treeRootId()).thenReturn(30L);
        when(caller.user()).thenReturn(new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER));
        when(caller.originExecution()).thenReturn(origin);
        BrowserKey browserKey = caller.browserKey();
        when(tabs.list(eq(browserKey), any())).thenReturn(new BrowserTabs(true, List.of(new CdpTarget("T1", "화면", "https://login.example.com/"))));
    }


    @Test
    @DisplayName("로그인 카드가 기다리는 탭만 막고, 같은 로그인을 다시 부탁받았으면 주소를 새로 열어 새 코드를 받고, 다른 방법을 부탁받았으면 그 방법의 화면에서 새 카드를 띄우라고 한다")
    void onlyWaitingCardHoldsTab() {
        assertThat(boundary.heldByCard(caller, "T1")).isEmpty();
        when(requests.waiting(7L, "T1")).thenReturn(true);

        assertThat(boundary.heldByCard(caller, "T1").orElseThrow().toString()).contains("login_screen", "browser_page_open", "새 코드", "다른 방법으로 로그인하겠다고 했으면", "앞 카드는 새 카드로 바뀌므로");
        verifyNoInteractions(pages);
    }


    @Test
    @DisplayName("로그인 카드를 기다리는 탭의 입력값은 비서에게 주지 않고, 그 밖에는 확인한 칸만 준다")
    void withholdsFieldsWhileCardWaits() {
        var screen = new ScreenRead("T1", PageRead.failed(PageReadStatus.UNKNOWN_TAB), null);
        when(pages.readableFields(any(), any(), any(), any())).thenReturn(Set.of("e1"));
        assertThat(boundary.readableFields(caller, screen)).containsExactly("e1");

        when(requests.waiting(7L, "T1")).thenReturn(true);
        assertThat(boundary.readableFields(caller, screen)).isEmpty();
    }


    @Test
    @DisplayName("승인 요청 주소는 주소로 직접 열지 않고, 화면의 간편 로그인 단추를 누르게 한다")
    void refusesAuthorizeAddress() {
        assertThat(LoginBoundary.oauth("https://accounts.example.com/oauth/authorize?client_id=a&response_type=code", RESOURCES).orElseThrow().toString())
            .contains("login_screen", "간편 로그인 단추를 누른다");
        assertThat(LoginBoundary.oauth("https://accounts.example.com/login", RESOURCES)).isEmpty();
    }


    @Test
    @DisplayName("넣은 본인 정보와 같은 글은 화면 읽기 결과의 JSON 안에서만 가리고 JSON 모양과 다른 글은 그대로 둔다")
    void masksIdentityInsideJson() {
        Map<String, Object> result = McpToolService.success("앞 글 {\"page_text\":\"가짜이름 님\",\"elements\":[{\"ref\":\"e1\",\"label\":\"가짜이름\"}]} 끝");
        when(identities.mask(7L)).thenReturn(Optional.empty());
        assertThat(boundary.withoutIdentity(caller, result)).isSameAs(result);

        when(identities.mask(7L)).thenReturn(Optional.of(text -> text.replace("가짜이름", "[입력한 값]")));
        assertThat(boundary.withoutIdentity(caller, result).toString())
            .contains("앞 글 {\"page_text\":\"[입력한 값] 님\",\"elements\":[{\"ref\":\"e1\",\"label\":\"[입력한 값]\"}]} 끝", "isError=false").doesNotContain("가짜이름");
    }
}
