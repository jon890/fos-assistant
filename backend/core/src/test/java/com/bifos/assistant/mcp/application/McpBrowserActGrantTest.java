package com.bifos.assistant.mcp.application;

import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialog;
import com.bifos.assistant.browser.application.BrowserWorkPages;
import com.bifos.assistant.mcp.browser.application.BrowserSiteTerms;
import com.bifos.assistant.mcp.browser.application.TestBrowserScopes;
import static org.mockito.ArgumentMatchers.argThat;
import com.bifos.assistant.browser.application.dto.PageActScreen;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.mcp.application.port.EarlierLoginCards;
import com.bifos.assistant.mcp.browser.application.BrowserOwnedSites;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.domain.CdpFailure;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.UserBrowserRevival;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.runcard.application.BrowserRunFrames;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserRefusalNotices;
import com.bifos.assistant.mcp.application.port.BrowserTabRequests;
import com.bifos.assistant.mcp.browser.application.LoginScreenGuard;
import com.bifos.assistant.mcp.browser.application.McpBrowserClicks;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.mcp.browser.application.dto.PurchaseActOutcome;
import com.bifos.assistant.mcp.browser.application.dto.ObservedClick;
import com.bifos.assistant.proactive.check.application.BrowserStartPolicy;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageClick;
import com.bifos.assistant.orchestration.application.RunWorkLogs;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 화면 조작 도구가 구매 탭 허락이 있으면 카드 없이 그 결과를, 없으면 지금처럼 카드를 돌려주는지 본다(purchase-flow 설계 「PR1 구매 탭 허락」). */
class McpBrowserActGrantTest {
    private static final McpBrowserTabDefinitions RESOURCES = new McpBrowserTabDefinitions();

    private final BrowserPageActs acts = mock(BrowserPageActs.class);
    private final BrowserAgentControl control = mock(BrowserAgentControl.class);
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final BrowserTabRequests requests = mock(BrowserTabRequests.class);
    private final BrowserPurchaseGrant purchase = mock(BrowserPurchaseGrant.class);
    private final LoginScreenGuard loginGuard = mock(LoginScreenGuard.class);
    private final CurrentUser user = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private final AgentExecution execution = mock(AgentExecution.class);
    private final McpCaller caller = new McpCaller(user, execution, new McpCallContext("fos-root", "fos-root", "call_1"));
    private final List<PageStep> steps = List.of(PageStep.click("e1"));
    private final PageActLog log = new PageActLog(new WorkLogContext(7L, 1L, "아빠", null, 31L),
        "browser:mcp:31:" + Sha256.hex("fos-root\ncall_1"));
    private McpBrowserTabTools tools;


    @BeforeEach
    void setUp() {
        when(control.status(user)).thenReturn(AgentControlStatus.ALLOWED);
        when(execution.id()).thenReturn(31L);
        when(execution.treeRootId()).thenReturn(30L);
        when(execution.conversationId()).thenReturn(40L);
        when(purchase.clickRef(eq(caller), any(), eq("e1"))).thenReturn(Optional.of(new ObservedClick("e1", false)));
        screenOn("T1", new PageRead(PageReadStatus.OK, "shop.example.test", "상품", "", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "팝업 닫기")), false, "S1"));
        RunWorkLogs contexts = mock(RunWorkLogs.class);
        when(contexts.of(execution)).thenReturn(log.context());
        var ownedSites = mock(BrowserOwnedSites.class);
        when(ownedSites.owns(caller)).thenReturn(url -> false);
        when(ownedSites.sites(caller)).thenReturn(Optional.of(List.of()));
        BrowserToolSites toolSites = new BrowserToolSites();
        BrowserRunFrames frames = mock(BrowserRunFrames.class);
        TaskKnowledgeTrail trail = mock(TaskKnowledgeTrail.class);
        BrowserToolAccess access = new BrowserToolAccess(mock(BrowserStartPolicy.class), mock(UserBrowserRevival.class), mock(BrowserRefusalNotices.class),
            mock(BrowserTurnRequests.class), TestBrowserScopes.none(), RESOURCES);
        tools = new McpBrowserTabTools(control, tabs, requests, toolSites, frames, acts, access, purchase, contexts, trail, ownedSites,
            mock(EarlierLoginCards.class), loginGuard, TestBrowserScopes.none(),
            new McpBrowserClicks(tabs, acts, ownedSites, loginGuard, purchase, toolSites, frames, trail, TestBrowserScopes.none(), RESOURCES, new BrowserWorkPages()), RESOURCES, new McpBrowserActPlan(RESOURCES), mock(BrowserSiteTerms.class), new BrowserWorkPages());
    }


    @Test
    @DisplayName("허락이 있으면 승인 카드를 요청하지 않고 허락으로 한 결과를 돌려준다")
    void grantedActSkipsCard() {
        when(purchase.act(eq(caller), argThat((PageActScreen view) -> "T1".equals(view.tabId())), eq(steps), eq(false), eq(log), eq(false)))
            .thenReturn(Optional.of(new PurchaseActOutcome(false, Map.of("status", "done", "grant", "purchase"))));

        var result = tools.act(caller, "T1", steps);

        assertThat(result.get("isError")).isEqualTo(false);
        assertThat(result.toString()).contains("\"grant\":\"purchase\"");
    }


    @Test
    @DisplayName("조작 직전 읽기에서 닫은 알림창이 있으면 구매 허락이 있어도 누르지 않고 그 글을 돌려준다")
    void unseenAlertStopsAct() {
        PageRead read = new PageRead(PageReadStatus.OK, "shop.example.test", "상품", "", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "구매하기")), false, "S1");
        when(tabs.read(eq(7L), any(), any())).thenReturn(new ScreenRead("T1", read, null)
            .with(new PageDialogs(null, List.of(new PageDialog("alert", "가격이 바뀌었습니다")))));

        for (var result : List.of(tools.act(caller, "T1", steps), tools.click(caller, "T1", "e1"))) {
            assertThat(result.get("isError")).isEqualTo(true);
            assertThat(result.toString()).contains("page_changed", "가격이 바뀌었습니다");
        }
        verify(purchase, never()).act(any(), any(), any(), eq(false), any(), eq(false));
        verifyNoInteractions(acts);
    }


    @Test
    @DisplayName("허락 조건을 어기면 카드 없이 실패 결과로 까닭을 돌려준다")
    void refusedActIsError() {
        when(purchase.act(eq(caller), argThat((PageActScreen view) -> "T1".equals(view.tabId())), eq(steps), eq(false), eq(log), eq(false)))
            .thenReturn(Optional.of(new PurchaseActOutcome(true, Map.of("status", "purchase_option", "message", "승인한 옵션이 아니다"))));

        var result = tools.act(caller, "T1", steps);

        assertThat(result.get("isError")).isEqualTo(true);
        assertThat(result.toString()).contains("purchase_option");
    }


    @Test
    @DisplayName("구매 탭에서 단추 하나를 넘기면 누를 단계 없이 카드만 띄운다")
    void singleButtonHandoffSkipsAllSteps() {
        when(purchase.act(eq(caller), argThat((PageActScreen view) -> "T1".equals(view.tabId())), eq(List.of()), eq(true), eq(log), eq(false)))
            .thenReturn(Optional.of(new PurchaseActOutcome(false, Map.of("status", "handed_off", "done", 0))));
        when(requests.handOff(user, 31L, "T1")).thenReturn(true);

        assertThat(tools.act(caller, "T1", steps, true).toString()).contains("넘기기 카드", "\"done\":0");
        verify(requests).handOff(user, 31L, "T1");
    }


    @Test
    @DisplayName("구매 허락이 없으면 일반 화면 조작을 바로 실행하고, 사람이 브라우저를 쥐었으면 하지 않았다고 알린다")
    void noGrantActsDirectlyAndHeldIsReported() {
        when(purchase.act(eq(caller), argThat((PageActScreen view) -> "T1".equals(view.tabId())), eq(steps), eq(false), eq(log), eq(false))).thenReturn(Optional.empty());

        when(acts.act(eq(7L), argThat((PageActScreen view) -> "T1".equals(view.tabId())), any(), eq(steps), eq(false), eq(log))).thenReturn(new PageActResult(PageActStatus.DONE, 1));
        assertThat(tools.act(caller, "T1", steps).get("isError")).isEqualTo(false);
        verify(acts).act(eq(7L), argThat((PageActScreen view) -> "T1".equals(view.tabId())), any(), eq(steps), eq(false), eq(log));

        when(purchase.act(eq(caller), argThat((PageActScreen view) -> "T1".equals(view.tabId())), eq(steps), eq(false), eq(log), eq(false))).thenThrow(new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "held"));
        assertThat(tools.act(caller, "T1", steps).toString()).contains("human_held");
    }


    @Test
    @DisplayName("일반 단일 조작에서 다시 찾은 단추의 번호로 조작한다")
    void actUsesCurrentClickRef() {
        var current = List.of(PageStep.click("e3"));
        screenOn("T1", new PageRead(PageReadStatus.OK, "shop.example.test", "", "", false,
            List.of(Map.of("ref", "e3", "kind", "button", "label", "사이즈 펼치기")), false, "S1"));
        when(purchase.clickRef(eq(caller), any(), eq("e1"))).thenReturn(Optional.of(new ObservedClick("e3", true)));
        when(acts.act(eq(7L), any(PageActScreen.class), any(), eq(current), eq(false), eq(log))).thenReturn(new PageActResult(PageActStatus.DONE, 1));

        assertThat(tools.act(caller, "T1", steps).get("isError")).isEqualTo(false);
        verify(acts).act(eq(7L), any(PageActScreen.class), any(), eq(current), eq(false), eq(log));
    }


    @Test
    @DisplayName("구매 제한 탭의 클릭과 단일 조작은 현재 번호로 다시 찾지 않고 엄격하게 대조한다")
    void restrictedTabUsesStrictObservation() {
        when(purchase.restrictFreeClick(eq(caller), eq("T1"), any())).thenReturn(true);
        when(purchase.stale(eq(caller), any(), eq(List.of("e1")))).thenReturn(true);

        assertThat(tools.act(caller, "T1", steps).toString()).contains("page_changed");
        assertThat(tools.click(caller, "T1", "e1").toString()).contains("page_changed");
        verify(purchase, never()).clickRef(any(), any(), any());
        verifyNoInteractions(acts);
    }


    @Test
    @DisplayName("누르기 도구는 다시 찾은 번호로 로그인 화면을 확인한 뒤 그 단추를 누른다")
    void clickUsesCurrentRefForLoginAndClick() {
        screenOn("T1", new PageRead(PageReadStatus.OK, "shop.example.test", "", "", false,
            List.of(Map.of("ref", "e3", "kind", "button", "label", "사이즈 펼치기")), false, "S1"));
        when(purchase.clickRef(eq(caller), any(), eq("e1"))).thenReturn(Optional.of(new ObservedClick("e3", true)));
        when(acts.click(eq(7L), any(PageActScreen.class), eq("e3"), any(), eq(false)))
            .thenReturn(new PageClick(PageClick.Status.CLICKED, "shop.example.test"));

        assertThat(tools.click(caller, "T1", "e1").get("isError")).isEqualTo(false);
        var ordered = inOrder(loginGuard, acts);
        ordered.verify(loginGuard).refusal(caller, "T1", List.of("e3"));
        ordered.verify(acts).click(eq(7L), any(PageActScreen.class), eq("e3"), any(), eq(false));
    }


    @Test
    @DisplayName("화면이 멈춰 조작이나 누르기를 마치지 못하면 tab_crashed 로 주소를 다시 열라고 안내한다")
    void crashedTabIsReportedForActAndClick() {
        RuntimeException crashed = new IllegalStateException("page act failed",
            new CompletionException(new CdpFailure(CdpFailure.Kind.CRASHED, "Runtime.evaluate")));
        when(purchase.act(eq(caller), argThat((PageActScreen view) -> "T1".equals(view.tabId())), eq(steps), eq(false), eq(log), eq(false))).thenReturn(Optional.empty());
        when(acts.act(eq(7L), argThat((PageActScreen view) -> "T1".equals(view.tabId())), any(), eq(steps), eq(false), eq(log))).thenThrow(crashed);
        when(acts.click(eq(7L), argThat((PageActScreen view) -> "T1".equals(view.tabId())), eq("e1"), any(), eq(false))).thenThrow(crashed);

        String act = tools.act(caller, "T1", steps).toString();
        when(execution.id()).thenReturn(32L);
        String click = tools.click(caller, "T1", "e1").toString();

        assertThat(act).contains("tab_crashed", "browser_page_open", "채우던 값은 저장되지 않고 사라졌다").doesNotContain("act_unavailable");
        assertThat(click).contains("tab_crashed", "browser_page_open", "있었다면 사라졌다").doesNotContain("\"unavailable\"");
    }


    /** 서비스가 그 탭을 지금 화면으로 읽은 것으로 둔다. */
    private void screenOn(String tab, PageRead read) {
        when(tabs.read(eq(7L), any(), any())).thenReturn(new ScreenRead(tab, read, null));
    }
}
