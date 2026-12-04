package com.bifos.assistant.mcp.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.SiteOwner;
import com.bifos.assistant.mcp.application.port.ConnectorSiteOwners;
import com.bifos.assistant.mcp.application.port.ServiceConnectRequests;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 브라우저 도구가 플러그인이 맡는 사이트를 거절하는 경계다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 맡는 사이트」). */
class BrowserOwnedSitesTest {

    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private static final String GMAIL = "https://mail.google.com/";
    private final ConnectorSiteOwners owners = mock(ConnectorSiteOwners.class);
    private final ServiceConnectRequests requests = mock(ServiceConnectRequests.class);
    private final BrowserOwnedSites sites = new BrowserOwnedSites(owners, requests);
    private McpCaller caller;


    @BeforeEach
    void setUp() {
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(31L);
        caller = new McpCaller(OWNER, origin, new McpCallContext("root", "root", "call_1"));
    }


    @Test
    @DisplayName("맡는 플러그인이 없으면 거절하지 않는다")
    void notOwnedPasses() {
        when(owners.owner(OWNER, "https://example.com/")).thenReturn(Optional.empty());

        assertThat(sites.refusal(caller, "https://example.com/")).isEmpty();
    }


    @Test
    @DisplayName("연결된 플러그인이 맡으면 열지 않고 그 플러그인 도구로 하라고 알리며 카드는 띄우지 않는다")
    void connectedOwnerRefuses() {
        when(owners.owner(OWNER, GMAIL)).thenReturn(Optional.of(new SiteOwner("gmail", "Gmail", true, "/connections/gmail")));

        Map<String, Object> result = sites.refusal(caller, GMAIL).orElseThrow();

        assertThat(result.toString()).contains("plugin_site", "gmail", "\"connected\":true");
        assertThat(result.get("isError")).isEqualTo(true);
        verify(requests, never()).connectPlugin(OWNER, 31L, "gmail", true);
    }


    @Test
    @DisplayName("연결이 없는 플러그인이 맡으면 연결 칸 카드를 then 참으로 띄우고 거절한다")
    void unconnectedOwnerShowsCard() {
        when(owners.owner(OWNER, GMAIL)).thenReturn(Optional.of(new SiteOwner("gmail", "Gmail", false, "/connections/gmail")));
        when(requests.connectPlugin(OWNER, 31L, "gmail", true)).thenReturn(new LinkedHashMap<>(Map.of("status", ServiceConnectRequests.CONNECTION_REQUESTED)));

        Map<String, Object> result = sites.refusal(caller, GMAIL).orElseThrow();

        assertThat(result.toString()).contains("plugin_site", "연결 카드를 띄웠다");
        assertThat(result.get("isError")).isEqualTo(true);
    }


    @Test
    @DisplayName("맡는지 판정하지 못하면 열지 않고 unavailable 이다")
    void lookupFailureRefuses() {
        when(owners.owner(OWNER, GMAIL)).thenThrow(new IllegalStateException("catalog"));

        assertThat(sites.refusal(caller, GMAIL).orElseThrow().toString()).contains("unavailable");
        verify(requests, never()).connect(any(), anyLong(), anyString(), anyBoolean(), anyBoolean());
    }
}
