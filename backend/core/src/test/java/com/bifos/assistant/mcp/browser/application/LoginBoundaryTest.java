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
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.simpleauth.application.service.ModelScreenText;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 비서가 로그인 화면을 직접 다룰 때 남긴 경계를 본다(docs/features/browser/assistant-login/design.md 의 「서버에 남긴 것」). */
@DisplayName("비서가 다루는 로그인 화면의 경계")
class LoginBoundaryTest {

    private static final McpBrowserTabDefinitions RESOURCES = new McpBrowserTabDefinitions();

    private final LoginPages pages = mock(LoginPages.class);
    private final BrowserLoginRequests requests = mock(BrowserLoginRequests.class);
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final ModelScreenText screens = mock(ModelScreenText.class);
    private final LoginBoundary boundary = new LoginBoundary(pages, requests, tabs, RESOURCES, screens);
    private final McpCaller caller = mock(McpCaller.class);


    @BeforeEach
    void setUp() {
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(31L);
        when(origin.treeRootId()).thenReturn(30L);
        when(caller.user()).thenReturn(new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER));
        when(caller.originExecution()).thenReturn(origin);
        BrowserKey browserKey = caller.browserKey();
        when(tabs.list(eq(browserKey), any())).thenReturn(new BrowserTabs(true, List.of(new BrowserWindow("T1", "화면", "https://login.example.com/"))));
    }


    @Test
    @DisplayName("로그인 카드가 기다리는 탭만 막고, 카드가 떠 있는 동안 새로 열 수 있다고 하지 않는다")
    void onlyWaitingCardHoldsTab() {
        assertThat(boundary.heldByCard(caller, "T1")).isEmpty();
        when(requests.waiting(7L, "T1")).thenReturn(true);

        assertThat(boundary.heldByCard(caller, "T1").orElseThrow().toString()).contains("login_screen", "카드를 마치거나 그만둔 뒤")
            .doesNotContain("browser_page_open");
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
    @DisplayName("승인 요청 주소는 직접 열지 않고 로그인 화면을 읽어 카드로 넘기게 한다")
    void refusesAuthorizeAddress() {
        var refused = LoginBoundary.oauth("https://accounts.example.com/oauth/authorize?client_id=a&response_type=code", RESOURCES).orElseThrow();
        assertThat(refused).containsEntry("isError", true);
        assertThat(refused.toString())
            .contains("login_screen", "로그인 제공자의 승인 주소라 주소로 직접 열지 않았다", "그 사이트의 로그인 화면을 열고 browser_page_read 로 읽는다",
                "간편 로그인 제공자 단추는 직접 누르지 않고 url 없이 browser_login_needed 로 지금 화면을 알린다")
            .doesNotContain("간편 로그인 단추를 누른다");
        assertThat(LoginBoundary.oauth("https://accounts.example.com/login", RESOURCES)).isEmpty();
    }


    @Test
    @DisplayName("글만 가린 글로 바꾸고 사진과 실패 표시는 그대로 둔다")
    void masksOnlyText() {
        when(screens.result(7L, "가짜이름 님")).thenReturn("[입력한 값] 님");
        Map<String, Object> image = Map.of("type", "image", "data", "aGk=");

        assertThat(boundary.withoutIdentity(caller, Map.of("content", List.of(Map.of("type", "text", "text", "가짜이름 님"), image), "isError", true)))
            .isEqualTo(Map.of("content", List.of(Map.of("type", "text", "text", "[입력한 값] 님"), image), "isError", true));
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("등록부의 결과도 글만 가린 글로 바꾸고 실패 표시는 그대로 둔다")
    void masksRegistryResult(boolean error) {
        when(screens.result(7L, "가짜이름 님")).thenReturn("[입력한 값] 님");

        assertThat(boundary.withoutIdentity(caller, new McpToolResult("가짜이름 님", error)))
            .isEqualTo(new McpToolResult("[입력한 값] 님", error));
    }


    @Test
    @DisplayName("화면의 글은 나눈 자리의 앞뒤 글과 함께 가린다")
    void masksPageTextWithEdges() {
        when(screens.part(7L, "example.com", "앞", "가운데", "뒤")).thenReturn("가림");
        ScreenRead screen = new ScreenRead("T1", new PageRead(PageReadStatus.OK, "example.com", "", "가운데", true, List.of(), false, "문서"), null, "", "", null,
            PageDialogs.NONE, new ScreenRead.TextRest("", false, false, "앞", "뒤"), List.of());

        assertThat(boundary.pageText(caller, screen)).isEqualTo("가림");
        assertThat(screen.toString()).as("앞뒤 글은 화면 글이라 내지 않는다").doesNotContain("앞", "뒤");
    }
}
