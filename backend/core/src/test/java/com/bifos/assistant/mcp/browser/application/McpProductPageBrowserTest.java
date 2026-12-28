package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.browser.domain.BrowserKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserHtmlRead;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.application.dto.BrowserHtmlResponse;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.mcp.application.McpCallerResolver;
import com.bifos.assistant.mcp.application.McpCurrentCallerGuard;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class McpProductPageBrowserTest {

    private static final String URL = "https://shop.example.com/item";
    private static final McpToolName TOOL = McpToolName.PRODUCT_PAGE_READ;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final CurrentUser USER = new CurrentUser(7L, "reader@example.com", "사용자", 1L, UserRole.MEMBER);

    private final McpCallerResolver callers = mock(McpCallerResolver.class);
    private final McpCurrentCallerGuard guard = mock(McpCurrentCallerGuard.class);
    private final BrowserAgentControl control = mock(BrowserAgentControl.class);
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final BrowserTurnRequests turns = mock(BrowserTurnRequests.class);
    private final BrowserOwnedSites sites = mock(BrowserOwnedSites.class);
    private final BrowserHtmlRead html = mock(BrowserHtmlRead.class);
    private final McpPrincipal principal = mock(McpPrincipal.class);
    private final AgentExecution execution = mock(AgentExecution.class);
    private final McpCaller caller = new McpCaller(USER, execution, mock(McpCallContext.class));
    private final McpProductPageBrowser subject = new McpProductPageBrowser(callers, guard, control, tabs, turns, sites, html);
    private ObjectNode body;


    @BeforeEach
    void setUp() {
        body = JSON.createObjectNode().put("url", URL);
        body.putObject("_fos_ctx").put("sig", "fixture");
        when(callers.resolve(principal, TOOL, body.get("_fos_ctx"))).thenReturn(caller);
        when(control.status(USER)).thenReturn(AgentControlStatus.ALLOWED);
        when(sites.owns(caller)).thenReturn(url -> false);
        when(sites.sites(caller)).thenReturn(Optional.of(List.of()));
    }


    @ParameterizedTest
    @ValueSource(strings = {"https://shop.example.com/checkout/item", "https://pay.example.com/item", "https://shop.example.com/결제하기"})
    @DisplayName("주소에 결제나 주문을 뜻하는 말이 있어도 모델이 고른 상품 주소를 읽는다")
    void readsAddressChosenByModel(String url) {
        body.put("url", url);
        BrowserKey browserKey = caller.browserKey();
        when(tabs.running(browserKey)).thenReturn(Optional.of(mock(RunningBrowser.class)));
        when(html.read(browserKey, url, List.of())).thenReturn(BrowserHtmlResponse.response(url, 200, null, null, null));
        assertThat(subject.read(principal, body).outcome()).isEqualTo("response");
    }


    @ParameterizedTest
    @ValueSource(strings = {"", "file:///etc/hosts", "https://name:word@shop.example.com/item", "item"})
    @DisplayName("웹 주소의 꼴이 아니면 읽지 않는다")
    void rejectsMalformedAddress(String url) {
        body.put("url", url);
        BrowserKey browserKey = caller.browserKey();
        when(tabs.running(browserKey)).thenReturn(Optional.of(mock(RunningBrowser.class)));
        assertThat(subject.read(principal, body).outcome()).isEqualTo("blocked");
        verifyNoInteractions(html);
    }


    @Test
    @DisplayName("요청 본문에 다른 사용자를 적어도 서명된 실행 사용자의 브라우저만 읽는다")
    void usesOnlySignedCaller() {
        body.put("userId", 9L).put("tabId", "other-tab");
        BrowserKey browserKey = caller.browserKey();
        when(tabs.running(browserKey)).thenReturn(Optional.of(mock(RunningBrowser.class)));
        when(html.read(browserKey, URL, List.of())).thenReturn(BrowserHtmlResponse.response(URL, 200, null, null, null));
        assertThat(subject.read(principal, body).outcome()).isEqualTo("response");
        verify(html).read(browserKey, URL, List.of());
    }


    @Test
    @DisplayName("출처를 확인할 수 있는 실행 맥락이 없으면 브라우저에 닿지 않는다")
    void rejectsBadContext() {
        when(callers.resolve(principal, TOOL, body.get("_fos_ctx"))).thenThrow(new ApiException(ErrorCode.MCP_CALL_CONTEXT_INVALID, "invalid context"));
        assertThatThrownBy(() -> subject.read(principal, body)).isInstanceOf(ApiException.class);
        verifyNoInteractions(tabs, html);
    }


    @Test
    @DisplayName("조작을 끄거나 사용자의 브라우저가 꺼져 있으면 탭을 열거나 차례를 청하지 않는다")
    void skipsDisabledOrStoppedBrowser() {
        when(control.status(USER)).thenReturn(AgentControlStatus.USER_OFF, AgentControlStatus.ALLOWED);
        assertThat(subject.read(principal, body).outcome()).isEqualTo("unavailable");
        assertThat(subject.read(principal, body).outcome()).isEqualTo("unavailable");
        verifyNoInteractions(turns, html);
    }


    @Test
    @DisplayName("플러그인이 맡는 사이트와 브라우저 차례가 아닌 호출은 읽지 않는다")
    void checksOwnedSiteAndBrowserTurn() {
        BrowserKey browserKey = caller.browserKey();
        when(tabs.running(browserKey)).thenReturn(Optional.of(mock(RunningBrowser.class)));
        when(sites.owns(caller)).thenReturn(url -> true, url -> false);
        when(turns.refusal(execution)).thenReturn(Optional.of("다른 실행이 쓰고 있다"));
        assertThat(subject.read(principal, body).outcome()).isEqualTo("blocked");
        assertThat(subject.read(principal, body).outcome()).isEqualTo("unavailable");
        verifyNoInteractions(html);
    }


    @Test
    @DisplayName("원본을 읽는 중 실행 권한이 없어지면 본문을 보내지 않는다")
    void rechecksCallerAfterRead() {
        BrowserKey browserKey = caller.browserKey();
        when(tabs.running(browserKey)).thenReturn(Optional.of(mock(RunningBrowser.class)));
        when(html.read(browserKey, URL, List.of())).thenReturn(BrowserHtmlResponse.response(URL, 200, null, new byte[] {1}, "text/html"));
        doNothing().doThrow(new ApiException(ErrorCode.MCP_CALL_CONTEXT_INVALID, "invalid context")).when(guard).requireCurrent(caller);
        assertThatThrownBy(() -> subject.read(principal, body)).isInstanceOf(ApiException.class);
        verify(html).read(browserKey, URL, List.of());
    }
}
