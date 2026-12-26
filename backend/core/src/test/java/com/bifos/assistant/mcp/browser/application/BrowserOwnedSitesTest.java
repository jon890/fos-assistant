package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.browser.domain.OwnedSite;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.SiteOwner;
import com.bifos.assistant.mcp.application.port.ConnectorSiteOwners;
import com.bifos.assistant.mcp.application.port.ServiceConnectRequests;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 브라우저 도구가 플러그인이 맡는 사이트를 거절하는 경계다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 맡는 사이트」). */
class BrowserOwnedSitesTest {
    private static final McpBrowserTabDefinitions RESOURCES = new McpBrowserTabDefinitions();

    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private static final String GMAIL = "https://mail.google.com/";
    private final ConnectorSiteOwners owners = mock(ConnectorSiteOwners.class);
    private final ServiceConnectRequests requests = mock(ServiceConnectRequests.class);
    private final BrowserOwnedSites sites = new BrowserOwnedSites(owners, requests, RESOURCES);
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
    @DisplayName("이 서비스의 화면이면 카드 없이 거절하고, 서비스가 지금 화면을 거절했을 때도 같다")
    void ownServiceRefusesWithoutCard() {
        when(owners.owner(OWNER, "https://assistant.example/tasks/1")).thenReturn(Optional.of(SiteOwner.ownService()));
        when(owners.byId(OWNER, SiteOwner.OWN_SERVICE)).thenReturn(Optional.of(SiteOwner.ownService()));

        for (Map<String, Object> result : List.of(sites.refusal(caller, "https://assistant.example/tasks/1").orElseThrow(),
            sites.refusalFor(caller, SiteOwner.OWN_SERVICE))) {
            assertThat(result.toString()).contains("own_service", "이 서비스의 화면").doesNotContain("연결");
            assertThat(result.get("isError")).isEqualTo(true);
        }
        verifyNoInteractions(requests);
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
        verify(requests, never()).connect(any(), anyLong(), anyString(), anyBoolean(), anyBoolean(), any());
    }


    @Test
    @DisplayName("읽은 문서의 사이트를 플러그인이 맡거나 사이트를 알 수 없거나 확인하지 못하면 읽은 결과를 버린다")
    void refuseReadFailsClosed() {
        when(owners.owner(OWNER, "https://mail.example.com/")).thenReturn(Optional.of(new SiteOwner("gmail", "Gmail", true, "/connections/gmail")));
        when(owners.owner(OWNER, "https://example.com/")).thenReturn(Optional.empty());
        Map<String, Object> failure = new HashMap<>();

        assertThat(sites.refuseRead(caller, read("mail.example.com"), failure)).isTrue();
        assertThat(sites.refuseRead(caller, read("example.com"), new HashMap<>())).isFalse();
        assertThat(sites.refuseRead(caller, read(""), new HashMap<>())).isTrue();
        when(owners.owner(OWNER, "https://example.com/")).thenThrow(new IllegalStateException("catalog"));
        assertThat(sites.refuseRead(caller, read("example.com"), new HashMap<>())).isTrue();
    }


    private static PageRead read(String site) {
        return new PageRead(
            PageReadStatus.OK, site, "t", "x", false, List.of(), false, "S1");
    }


    @Test
    @DisplayName("서비스에 보낼 맡는 사이트 목록을 구하지 못하면 빈 값이고 확인하지 못했다는 결과로 끝낸다")
    void siteListFailsClosed() {
        when(owners.sites()).thenReturn(List.of(new OwnedSite("mail.google.com", "gmail")));
        assertThat(sites.sites(caller)).contains(List.of(new OwnedSite("mail.google.com", "gmail")));

        when(owners.sites()).thenThrow(new IllegalStateException("catalog"));
        assertThat(sites.sites(caller)).isEmpty();
        assertThat(sites.listUnavailable().toString()).contains("unavailable");
    }


    @Test
    @DisplayName("서비스가 맡는 사이트로 거절하면 그 플러그인의 연결 상태로 안내하고, 플러그인을 찾지 못하면 확인하지 못했다고 답한다")
    void refusalForServiceVerdict() {
        when(owners.byId(OWNER, "gmail")).thenReturn(Optional.of(new SiteOwner("gmail", "Gmail", true, "/connections/gmail")));
        when(owners.byId(OWNER, "gone")).thenReturn(Optional.empty());

        assertThat(sites.refusalFor(caller, "gmail").toString()).contains("Gmail 플러그인");
        assertThat(sites.refusalFor(caller, "gone").toString()).contains("unavailable");
        when(owners.byId(OWNER, "gmail")).thenThrow(new IllegalStateException("catalog"));
        assertThat(sites.refusalFor(caller, "gmail").toString()).contains("unavailable");
    }


    @Test
    @DisplayName("목적지 판정은 맡는지 알 수 없으면 맡는 것으로 본다")
    void ownsFailsClosed() {
        when(owners.owner(OWNER, GMAIL)).thenThrow(new IllegalStateException("catalog"));
        when(owners.owner(OWNER, "https://example.com/")).thenReturn(Optional.empty());

        assertThat(sites.owns(caller).test(GMAIL)).isTrue();
        assertThat(sites.owns(caller).test("https://example.com/")).isFalse();
    }


    @Test
    @DisplayName("연결 카드 요청이 일시 실패하면 한 번만 다시 요청하게 한다")
    void retriesCardOnce() {
        when(owners.owner(OWNER, GMAIL)).thenReturn(Optional.of(new SiteOwner("gmail", "Gmail", false, "/connections/gmail")));
        when(requests.connectPlugin(OWNER, 31L, "gmail", true)).thenThrow(new IllegalStateException("catalog"));

        assertThat(sites.refusal(caller, GMAIL).orElseThrow().toString())
            .contains("remaining_attempts", "plugin_site", "service_connect", "connector_id", "\"connector\":\"gmail\"", "Gmail", "/connections/gmail");
        assertThat(sites.refusal(caller, GMAIL).orElseThrow().toString())
            .contains("retry_exhausted", "\"connector\":\"gmail\"", "Gmail", "/connections/gmail", "마크다운 링크");
    }
}
