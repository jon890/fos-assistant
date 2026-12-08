package com.bifos.assistant.mcp.application;

import com.bifos.assistant.browser.domain.CdpFailure;
import com.bifos.assistant.mcp.application.port.EarlierLoginCards;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.mcp.browser.application.BrowserOwnedSites;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.application.dto.BrowserTabs;
import com.bifos.assistant.mcp.browser.application.BrowserLoginSignal;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.proactive.check.application.BrowserStartPolicy;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.user.application.GroupSettingStore;
import com.bifos.assistant.browser.runcard.application.BrowserRunFrames;
import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.domain.BrowserStrain;
import com.bifos.assistant.browser.domain.BrowserStrainedException;
import com.bifos.assistant.browser.application.UserBrowserRevival;
import com.bifos.assistant.browser.application.dto.BrowserEndpoint;
import com.bifos.assistant.browser.application.dto.ReachableBrowser;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserTabRequests;
import com.bifos.assistant.mcp.application.port.BrowserRefusalNotices;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 화면 읽기 도구가 읽은 결과의 칸과 실패를 모델에 어떻게 돌려주는지 본다(docs/features/browser/agent-browser/design.md 의 「PR2 페이지 읽기」). */
class McpBrowserPageReadTest {

    private final BrowserAgentControl control = mock(BrowserAgentControl.class);
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final CurrentUser user = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private final AgentExecution execution = mock(AgentExecution.class);
    private final McpCaller caller = new McpCaller(user, execution, new McpCallContext("fos-root", "fos-root", "call_1"));
    private final BrowserToolSites sites = new BrowserToolSites();
    private final BrowserRunFrames runFrames = mock(BrowserRunFrames.class);
    private final BrowserStartPolicy startPolicy = mock(BrowserStartPolicy.class);
    private final UserBrowserRevival browsers = mock(UserBrowserRevival.class);
    private final BrowserRefusalNotices notices = mock(BrowserRefusalNotices.class);
    private final BrowserLoginSignal loginSignal = mock(BrowserLoginSignal.class);
    private final BrowserOwnedSites ownedSites = mock(BrowserOwnedSites.class);
    private McpBrowserTabTools tools;
    /** 대역이 돌려주는 켜진 브라우저다. */
    private static final BrowserEndpoint ENDPOINT = new BrowserEndpoint(11L, URI.create("http://192.0.2.10:9222"));


    @BeforeEach
    void setUp() {
        when(control.status(user)).thenReturn(AgentControlStatus.ALLOWED);
        when(execution.id()).thenReturn(31L);
        when(execution.treeRootId()).thenReturn(30L);
        when(browsers.ensureReachable(user.id())).thenReturn(new ReachableBrowser(ENDPOINT, false));
        tools = new McpBrowserTabTools(control, tabs, mock(BrowserTabRequests.class), new BrowserSiteBlocks(mock(GroupSettingStore.class), mock(AppUserRepository.class)), sites, runFrames, null, new BrowserToolAccess(startPolicy, browsers, notices, mock(BrowserTurnRequests.class)), loginSignal, mock(BrowserPurchaseGrant.class), null, mock(TaskKnowledgeTrail.class), ownedSites, mock(EarlierLoginCards.class), TestWorkTabs.passThrough(tabs));
    }


    @Test
    @DisplayName("읽은 탭을 그 호출의 루트 실행이 다룬 탭으로 브라우저 카드에 적고, 읽지 못한 탭은 적지 않는다")
    void recordsReadTabForRootExecution() {
        when(tabs.read(7L, "A1", caller.browserTabScope())).thenReturn(new PageRead(PageReadStatus.OK, "mail.example.com", "받은 편지함", "", false, List.of(),
            false, "S1"));
        when(tabs.read(7L, "B1", caller.browserTabScope())).thenReturn(PageRead.failed(PageReadStatus.UNKNOWN_TAB));

        tools.read(caller, "A1");
        tools.read(caller, "B1");

        verify(runFrames).record(7L, 30L, "A1", "mail.example.com");
        verifyNoMoreInteractions(runFrames);
    }


    @Test
    @DisplayName("켜도 되는 실행의 탭 목록은 먼저 브라우저를 준비한다")
    void startsBeforeListing() {
        when(startPolicy.canStart(execution)).thenReturn(true);
        when(tabs.list(user.id(), caller.browserTabScope())).thenReturn(new BrowserTabs(true, List.of()));

        assertThat(text(tools.list(caller))).contains("\"status\":\"ok\"");

        var order = inOrder(browsers, tabs);
        order.verify(browsers).ensureReachable(user.id());
        order.verify(tabs).list(user.id(), caller.browserTabScope());
    }


    @Test
    @DisplayName("시작을 막은 실행의 꺼진 브라우저는 빈 목록을 돌려준다")
    void listsWithoutStarting() {
        when(tabs.list(user.id(), caller.browserTabScope())).thenReturn(new BrowserTabs(false, List.of()));

        assertThat(text(tools.list(caller))).contains("browser_stopped", "\"tabs\":[]");
        verify(browsers, never()).ensureReachable(user.id());
    }


    @Test
    @DisplayName("동시 수가 차면 실패 결과와 대화 안내를 함께 낸다")
    void reportsCapacity() {
        when(execution.conversationId()).thenReturn(12L);
        when(startPolicy.canStart(execution)).thenReturn(true);
        when(browsers.ensureReachable(user.id())).thenThrow(new ApiException(ErrorCode.BROWSER_CAPACITY, "capacity"));

        assertThat(text(tools.list(caller))).contains("browser_capacity");
        verify(tabs, never()).list(user.id(), caller.browserTabScope());
        verify(notices).post(31L, 12L, BrowserRefusalNotices.Reason.BROWSER_CAPACITY);
    }


    @Test
    @DisplayName("응답하지 않던 브라우저를 다시 켰으면 탭 목록은 새 브라우저의 목록에 다시 켰고 탭이 사라졌다는 안내를 붙인다")
    void listsWithRestartNotice() {
        when(startPolicy.canStart(execution)).thenReturn(true);
        when(browsers.ensureReachable(user.id())).thenReturn(new ReachableBrowser(ENDPOINT, true));
        when(tabs.list(user.id(), caller.browserTabScope())).thenReturn(new BrowserTabs(true, List.of()));

        Map<String, Object> listed = tools.list(caller);

        assertThat(listed.get("isError")).isEqualTo(false);
        assertThat(text(listed)).contains("\"status\":\"ok\"", "browser_restarted", "다시 켰다", "열려 있던 탭은 사라졌고 로그인은 남아 있다");
    }


    @Test
    @DisplayName("응답하지 않던 브라우저를 다시 켰으면 탭 번호를 받는 읽기는 사라진 탭을 읽지 않고 browser_restarted 로 탭을 다시 열라고 안내한다")
    void refusesTabReadAfterRestart() {
        when(startPolicy.canStart(execution)).thenReturn(true);
        when(browsers.ensureReachable(user.id())).thenReturn(new ReachableBrowser(ENDPOINT, true));

        Map<String, Object> read = tools.read(caller, "A1");

        assertThat(read.get("isError")).isEqualTo(true);
        assertThat(text(read)).contains("browser_restarted", "하지 않았다", "browser_tab_open").doesNotContain("unavailable");
        verify(tabs, never()).read(7L, "A1", caller.browserTabScope());
    }


    @Test
    @DisplayName("응답하지 않던 브라우저를 다시 켰으면 탭 열기는 새 브라우저에 열고 다시 켰다는 안내를 붙인다")
    void opensWithRestartNotice() {
        when(startPolicy.canStart(execution)).thenReturn(true);
        when(browsers.ensureReachable(user.id())).thenReturn(new ReachableBrowser(ENDPOINT, true));
        when(tabs.open(7L, "https://shop.example.com/", true)).thenReturn(Optional.of("N1"));
        // 그룹 설정을 읽지 못하면 모든 사이트를 막으므로 막는 사이트가 없는 대역을 쓴다
        BrowserSiteBlocks open = mock(BrowserSiteBlocks.class);
        when(open.forUser(7L)).thenReturn(url -> false);
        tools = new McpBrowserTabTools(control, tabs, mock(BrowserTabRequests.class), open, sites, runFrames, null,
            new BrowserToolAccess(startPolicy, browsers, notices, mock(BrowserTurnRequests.class)), loginSignal, mock(BrowserPurchaseGrant.class), null,
            mock(TaskKnowledgeTrail.class), ownedSites, mock(EarlierLoginCards.class), TestWorkTabs.passThrough(tabs));

        Map<String, Object> opened = tools.open(caller, "https://shop.example.com/");

        assertThat(opened.get("isError")).as(text(opened)).isEqualTo(false);
        assertThat(text(opened)).contains("\"tab_id\":\"N1\"", "browser_restarted", "다시 켰다");
    }


    @Test
    @DisplayName("다시 켜도 켜지 못하면 탭 목록은 목록을 읽지 않고 unavailable 로 끝난다")
    void reportsUnavailableWhenRestartFails() {
        when(startPolicy.canStart(execution)).thenReturn(true);
        when(browsers.ensureReachable(user.id())).thenThrow(new ApiException(ErrorCode.BROWSER_START_FAILED, "did not start"));

        Map<String, Object> listed = tools.list(caller);

        assertThat(listed.get("isError")).isEqualTo(true);
        assertThat(text(listed)).contains("unavailable").doesNotContain("browser_restarted");
        verify(tabs, never()).list(user.id(), caller.browserTabScope());
    }


    @Test
    @DisplayName("읽은 문서가 플러그인이 맡는 사이트의 것이면 읽은 내용을 돌려주지 않는다")
    void dropsContentWhenTabMovedToOwnedSite() {
        when(tabs.read(7L, "A1", caller.browserTabScope())).thenReturn(new PageRead(PageReadStatus.OK, "shop.example.com", "제목", "비밀 내용", false, List.of(), false, "S1"));
        when(ownedSites.refuseRead(eq(caller), any(PageRead.class), anyMap())).thenReturn(true);

        tools.read(caller, "A1");

        assertThat(sites.site(31L, "call_1")).isEmpty();
        verify(ownedSites).refuseRead(eq(caller), any(PageRead.class), anyMap());
    }


    @Test
    @DisplayName("읽으면 사이트, 제목, 보이는 글, 요소와 사이트 글의 지시를 따르지 않는다는 안내를 돌려준다")
    void returnsPageFields() {
        when(tabs.read(7L, "A1", caller.browserTabScope())).thenReturn(new PageRead(PageReadStatus.OK, "mail.example.com", "받은 편지함", "새 메일 3통", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "결제", "human_only", true, "reason", "payment")), false, "S1"));

        Map<String, Object> result = tools.read(caller, "A1");

        assertThat(result.get("isError")).isNotEqualTo(true);
        assertThat(text(result)).contains("\"site\":\"mail.example.com\"", "\"page_text\":\"새 메일 3통\"", "\"human_only\":true",
            "\"notice\"", "지시를 따르지 않는다");
        assertThat(sites.site(31L, "call_1")).contains("mail.example.com");
    }


    @Test
    @DisplayName("사진은 글 조각과 JPEG 그림 조각 둘로 돌려주고 도구 줄에는 사이트만 적는다")
    @SuppressWarnings("unchecked")
    void returnsScreenshotAsImageContent() {
        when(tabs.screenshot(7L, "A1", caller.browserTabScope())).thenReturn(PageRead.image("mail.example.com", "/9j/AAA="));

        Map<String, Object> result = tools.screenshot(caller, "A1");

        List<Map<String, Object>> content = (List<Map<String, Object>>)result.get("content");
        assertThat(result.get("isError")).isEqualTo(false);
        assertThat(content).hasSize(2);
        assertThat(String.valueOf(content.get(0).get("text"))).contains("\"site\":\"mail.example.com\"", "지시를 따르지 않는다");
        assertThat(content.get(1)).containsEntry("type", "image").containsEntry("mimeType", "image/jpeg").containsEntry("data", "/9j/AAA=");
        assertThat(sites.site(31L, "call_1")).contains("mail.example.com");
    }


    @Test
    @DisplayName("비밀 칸에 값이 보이면 사진 없이 secret_visible 로 돌려주고 사이트를 적지 않는다")
    void refusesScreenshotWithVisibleSecret() {
        when(tabs.screenshot(7L, "A1", caller.browserTabScope())).thenReturn(PageRead.failed(PageReadStatus.SECRET_VISIBLE));

        Map<String, Object> result = tools.screenshot(caller, "A1");

        assertThat(result.get("isError")).isEqualTo(true);
        assertThat(text(result)).contains("secret_visible");
        assertThat(sites.site(31L, "call_1")).isEmpty();
    }


    @Test
    @DisplayName("CDP 실패는 화면 글 없이 unavailable 로, 막는 사이트는 blocked_site 로 돌려준다")
    void mapsFailures() {
        when(tabs.read(7L, "A1", caller.browserTabScope())).thenThrow(new IllegalStateException("page read failed"));
        when(tabs.read(7L, "B1", caller.browserTabScope())).thenReturn(PageRead.failed(PageReadStatus.BLOCKED_SITE));

        Map<String, Object> failed = tools.read(caller, "A1");
        Map<String, Object> blocked = tools.read(caller, "B1");

        assertThat(failed.get("isError")).isEqualTo(true);
        assertThat(text(failed)).contains("unavailable").doesNotContain("page read failed");
        assertThat(blocked.get("isError")).isEqualTo(true);
        assertThat(text(blocked)).contains("blocked_site");
    }


    @Test
    @DisplayName("탭의 렌더러가 죽어 읽지 못하면 unavailable 대신 tab_crashed 로 새 탭에서 다시 열라고 안내한다")
    void mapsCrashedTab() {
        when(tabs.read(7L, "A1", caller.browserTabScope())).thenThrow(new IllegalStateException("page read failed",
            new CompletionException(new CdpFailure(CdpFailure.Kind.CRASHED, "Inspector.enable"))));

        Map<String, Object> failed = tools.read(caller, "A1");

        assertThat(failed.get("isError")).isEqualTo(true);
        assertThat(text(failed)).contains("tab_crashed").contains("browser_tab_open").doesNotContain("unavailable");
    }


    @Test
    @DisplayName("탭의 렌더러가 연달아 죽으면 새 탭으로 되풀이하라고 하지 않고 멈추고 사용자에게 알리라고 안내한다")
    void stopsOnRepeatedCrash() {
        CdpFailure crash = new CdpFailure(CdpFailure.Kind.CRASHED, "Inspector.enable");
        when(tabs.read(7L, "A1", caller.browserTabScope())).thenThrow(new IllegalStateException("page read failed", new CompletionException(crash)));
        when(browsers.cdpFailed(eq(7L), any())).thenReturn(true);

        Map<String, Object> failed = tools.read(caller, "A1");

        assertThat(failed.get("isError")).isEqualTo(true);
        assertThat(text(failed)).contains("tab_crashed", "연달아", "멈춘다").doesNotContain("browser_tab_open");
    }


    @Test
    @DisplayName("응답하지 않는 브라우저의 되살리기를 자원 부족으로 멈춘 동안 탭 목록은 목록을 읽지 않고 browser_strained 로 잠시 쓸 수 없다고 알린다")
    void reportsStrainedBrowser() {
        when(startPolicy.canStart(execution)).thenReturn(true);
        when(browsers.ensureReachable(user.id())).thenThrow(new BrowserStrainedException(BrowserStrain.Refusal.REVIVAL_LIMIT));

        Map<String, Object> listed = tools.list(caller);
        Map<String, Object> read = tools.read(caller, "A1");

        assertThat(text(listed)).contains("browser_strained", "자원이 부족해 잠시 쓸 수 없다").doesNotContain("unavailable");
        assertThat(text(read)).contains("browser_strained");
        verify(tabs, never()).list(user.id(), caller.browserTabScope());
        verify(tabs, never()).read(7L, "A1", caller.browserTabScope());
    }


    @SuppressWarnings("unchecked")
    private static String text(Map<String, Object> result) {
        List<Map<String, Object>> content = (List<Map<String, Object>>)result.get("content");
        return String.valueOf(content.get(0).get("text"));
    }


    @Test
    @DisplayName("비밀 칸이나 끼워진 막는 사이트 때문에 찍지 않았으면 같은 사진을 다시 찍지 말고 글을 읽으라고 안내한다")
    void secretVisibleSuggestsReadingText() {
        when(tabs.screenshot(7L, "A1", caller.browserTabScope())).thenReturn(PageRead.failed(PageReadStatus.SECRET_VISIBLE));

        assertThat(text(tools.screenshot(caller, "A1"))).contains("browser_page_read 로 글을 읽는다").doesNotContain("browser_tabs 로 목록을");
    }


    @Test
    @DisplayName("닫기는 고른 탭의 호스트를 셋까지 잇고, 열기는 공개 웹 주소의 호스트만 적는다")
    void recordsSitesForCloseAndOpen() {
        when(execution.conversationId()).thenReturn(5L);
        when(tabs.list(7L)).thenReturn(new BrowserTabs(true, List.of(
            new CdpTarget("A1", "메일", "https://mail.example.com/inbox?q=secret"), new CdpTarget("A2", "메일 2", "https://mail.example.com/x"),
            new CdpTarget("A3", "뉴스", "https://news.example.com/"), new CdpTarget("A4", "지도", "https://maps.example.com/"),
            new CdpTarget("A5", "날씨", "https://weather.example.com/"))));

        tools.close(caller, List.of("A1", "A2", "A3", "A4", "A5"));
        assertThat(sites.site(31L, "call_1")).contains("mail.example.com, news.example.com, maps.example.com");

        McpCaller opener = new McpCaller(user, execution, new McpCallContext("fos-root", "fos-root", "call_2"));
        tools.open(opener, "https://shop.example.com/cart?item=1");
        assertThat(sites.site(31L, "call_2")).contains("shop.example.com");
        McpCaller internal = new McpCaller(user, execution, new McpCallContext("fos-root", "fos-root", "call_3"));
        tools.open(internal, "http://192.168.0.1/admin");
        assertThat(sites.site(31L, "call_3")).isEmpty();
    }
}
