package com.bifos.assistant.mcp.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import com.bifos.assistant.browser.simpleauth.application.service.ModelScreenText;
import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserWorkPages;
import com.bifos.assistant.browser.application.UserBrowserRevival;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.application.dto.BrowserEndpoint;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.dto.ReachableBrowser;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.runcard.application.BrowserRunFrames;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserRefusalNotices;
import com.bifos.assistant.mcp.application.port.BrowserTabRequests;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants.Bound;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions;
import com.bifos.assistant.mcp.browser.application.BrowserOwnedSites;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.mcp.browser.application.BrowserReadNotices;
import com.bifos.assistant.mcp.browser.application.BrowserSiteTerms;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.browser.simpleauth.application.HeldIdentities;
import com.bifos.assistant.mcp.browser.application.LoginBoundary;
import com.bifos.assistant.mcp.browser.application.LoginScreenGuard;
import com.bifos.assistant.mcp.browser.application.McpBrowserClicks;
import com.bifos.assistant.mcp.browser.application.McpBrowserRetries;
import com.bifos.assistant.mcp.browser.application.support.MoneyActionJudge;
import com.bifos.assistant.mcp.browser.application.service.MoneyPressGate;
import com.bifos.assistant.mcp.browser.application.TestBrowserScopes;
import com.bifos.assistant.mcp.domain.BrowserToolText;
import com.bifos.assistant.mcp.browser.application.dto.MoneyPress;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.orchestration.delegation.application.DelegationOutput;
import com.bifos.assistant.orchestration.trace.application.RunWorkLogs;
import com.bifos.assistant.proactive.check.application.BrowserStartPolicy;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 마지막 선택으로 승인받아 맡은 구매 탭을 비서가 purchase 를 붙이지 않고 조작할 때다. 비서가 읽은 화면은 구매용 읽기라 요소의 effect 와 delegatable 이 일반 읽기와 다르다.
 */
class ChoiceOrderSheetActTest {
    private static final McpBrowserTabDefinitions RESOURCES = new McpBrowserTabDefinitions();
    private static final MoneyPress MONEY = new MoneyPress(MoneyPress.Kind.NONE, false, "약관 칸을 켠다");
    private static final List<PageStep> AGREE = List.of(PageStep.click("e1"));
    private static final List<PageStep> PAY = List.of(PageStep.click("e3"));

    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final BrowserPageActs acts = mock(BrowserPageActs.class);
    private final AgentExecution execution = mock(AgentExecution.class);
    private final McpCaller caller = new McpCaller(new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER), execution,
        new McpCallContext("fos-root", "fos-root", "call_1"));
    private McpBrowserTabTools tools;


    @BeforeEach
    void setUp() {
        var preparation = mock(PurchasePreparationGrants.class);
        var sites = new BrowserToolSites();
        var grant = new BrowserPurchaseGrant(null, preparation, tabs, acts, RESOURCES, mock(DelegationOutput.class), mock(PurchaseSubmissions.class), sites);
        when(execution.id()).thenReturn(31L);
        when(execution.treeRootId()).thenReturn(30L);
        when(execution.conversationId()).thenReturn(12L);
        when(preparation.usesChoice(execution)).thenReturn(true);
        when(preparation.allows(anyLong(), any(), any())).thenReturn(true);
        when(preparation.bind(any(), any(), any(), any(), anyBoolean())).thenReturn(Optional.of(new Bound(UUID.randomUUID(), 1L, "T1", Instant.EPOCH, "S1")));
        when(tabs.withScreenAccess(any(), any())).thenAnswer(call -> call.<Supplier<Object>>getArgument(1).get());
        when(tabs.screenSince(any())).thenReturn(Optional.of(Instant.EPOCH));
        when(acts.assigned(any(), any(), any(), any(), any(), any())).thenReturn(new PageActResult(PageActStatus.DONE, 1, "T1"));
        when(acts.act(any(), any(), any(), any(), anyBoolean(), any())).thenReturn(new PageActResult(PageActStatus.DONE, 2, "T1"));

        var ownedSites = mock(BrowserOwnedSites.class);
        when(ownedSites.sites(any())).thenReturn(Optional.of(List.of()));
        when(ownedSites.owns(any())).thenReturn(url -> false);
        var browsers = mock(UserBrowserRevival.class);
        when(browsers.ensureReachable(7L)).thenReturn(new ReachableBrowser(new BrowserEndpoint(11L, URI.create("http://192.0.2.10:9222"), "container"), false));
        var logs = mock(RunWorkLogs.class);
        when(logs.of(any(AgentExecution.class))).thenReturn(new WorkLogContext(7L, 1L, "아빠", null, 31L));
        var control = mock(BrowserAgentControl.class);
        when(control.status(any())).thenReturn(AgentControlStatus.ALLOWED);
        var access = new BrowserToolAccess(mock(BrowserStartPolicy.class), browsers, mock(BrowserRefusalNotices.class), grantedTurns(),
            TestBrowserScopes.none(), RESOURCES);
        var frames = mock(BrowserRunFrames.class);
        var trail = mock(TaskKnowledgeTrail.class);
        var guard = mock(LoginScreenGuard.class);
        var pages = new BrowserWorkPages();
        tools = new McpBrowserTabTools(control, tabs, mock(BrowserTabRequests.class), sites, frames, acts, access, grant, logs, trail, ownedSites,
            guard, new LoginBoundary(new ModelScreenText(new HeldIdentities(Clock.systemUTC()))),
            TestBrowserScopes.none(), new McpBrowserClicks(tabs, acts, ownedSites, guard, grant, sites, frames, trail, TestBrowserScopes.none(), RESOURCES, pages),
            RESOURCES, new McpBrowserActPlan(RESOURCES), mock(BrowserSiteTerms.class), pages, new BrowserReadNotices(),
            new MoneyPressGate(new MoneyActionJudge(run -> Optional.empty(), new ModelScreenText(new HeldIdentities(Clock.systemUTC()))), grant, new McpBrowserRetries(), RESOURCES, sites, null));
        shows(true, "[필수] 결제 대행 서비스 약관 동의");
        tools.read(caller);
    }


    /**
     * 첫 약관의 이름이 {@code first} 인 화면을 보인다.
     *
     * @param sheet 일반 읽기가 결제 화면으로 잠그는 주문서인가
     */
    private void shows(boolean sheet, String first) {
        when(tabs.read(any(), any(), any())).thenReturn(screen(first, sheet, false));
        when(tabs.readAssigned(any(), any(), any(), any(), any(), any())).thenReturn(screen(first, sheet, true));
    }


    private static ScreenRead screen(String first, boolean sheet, boolean assigned) {
        List<Map<String, Object>> elements = List.of(element("e1", "input", first, true, sheet, assigned), element("e2", "input", "[필수] 개인정보 제공 동의", true, sheet, assigned),
            element("e3", "button", "16,000원 결제하기", false, sheet, assigned), payment("e4", sheet && !assigned, assigned));
        boolean locked = sheet && !assigned;
        return new ScreenRead("T1", new PageRead(PageReadStatus.OK, "shop.example.com", "주문서", "", false, elements, false, "S1", "", locked, false,
            locked ? "payment_submit:due" : "", ""), null, "https://shop.example.com/order", "1");
    }


    private static Map<String, Object> element(String ref, String kind, String label, boolean toggle, boolean sheet, boolean assigned) {
        Map<String, Object> row = new LinkedHashMap<>(Map.of("ref", ref, "kind", kind, "label", label, "effect", sheet && !assigned ? "locked" : "blocked"));
        if (toggle) {
            row.put("toggle", true);
            row.put("checked", false);
        }
        if (assigned) {
            row.put("delegatable", true);
        }
        return row;
    }


    /** 일반 읽기만 결제라고 표시하는 요소다. */
    private static Map<String, Object> payment(String ref, boolean marked, boolean assigned) {
        Map<String, Object> row = element(ref, "button", "주문 확정", true, marked, assigned);
        if (marked) {
            row.put("human_only", true);
            row.put("reason", "payment");
        }
        return row;
    }


    private void pressed(int times, List<PageStep> steps) {
        verify(acts, times(times)).assigned(any(), any(), any(), eq(steps), any(), any());
    }


    @Test
    @DisplayName("승인받은 주문서의 필수 약관은 purchase 를 빼고 켜도 화면이 바뀌었다고 하지 않고 바로 켠다. 누르기의 결과를 적지 못하는 도구로는 켜지 않고 묶음 조작을 안내한다")
    void agreesWithoutPurchase() {
        assertThat(tools.act(caller, AGREE, false, false, null, MONEY).toString()).contains("\"done\":1");
        assertThat(tools.click(caller, "e1").toString()).as("누르기의 결과를 적지 못하는 도구").contains("money_required", "browser_page_act");
        assertThat(tools.purchase(caller, AGREE, MONEY).toString()).as("purchase 를 붙인 조작").contains("\"done\":1");
        pressed(2, AGREE);

        List<PageStep> both = List.of(PageStep.click("e1"), PageStep.click("e2"));
        assertThat(tools.act(caller, both, false, false, null, MONEY).toString()).contains("\"done\":1");
        pressed(1, both);
        verify(acts, never()).act(any(), any(), any(), any(), anyBoolean(), any());
    }


    @Test
    @DisplayName("승인받은 주문서의 결제 단추는 purchase 없이 누르지 않고, 화면이 바뀌었다는 답 대신 까닭과 제출하는 방법을 알린다. 약관과 묶어 보내도 하나도 누르지 않는다")
    void refusesPaymentButtonWithReason() {
        for (String told : List.of(tools.act(caller, PAY, false, false, null, MONEY).toString(), tools.click(caller, "e3").toString(),
            tools.act(caller, List.of(PageStep.click("e1"), PageStep.click("e3")), false, false, null, MONEY).toString())) {
            assertThat(told).contains("purchase_required", "purchase=true", "submission").doesNotContain("page_changed");
        }
        verify(acts, never()).assigned(any(), any(), any(), any(), any(), any());
        verify(acts, never()).act(any(), any(), any(), any(), anyBoolean(), any());
        verify(acts, never()).click(any(), any(), any(), any(), anyBoolean());
    }


    @Test
    @DisplayName("일반 읽기가 결제라고 표시한 요소는 purchase 없이 누르지 않고 제출하는 방법을 알린다")
    void refusesElementMarkedAsPayment() {
        for (String told : List.of(tools.act(caller, List.of(PageStep.click("e4")), false, false, null, MONEY).toString(), tools.click(caller, "e4").toString(),
            tools.act(caller, List.of(PageStep.click("e1"), PageStep.click("e4")), false, false, null, MONEY).toString())) {
            assertThat(told).contains("purchase_required").doesNotContain("\"done\":1");
        }
        verify(acts, never()).assigned(any(), any(), any(), any(), any(), any());
        verify(acts, never()).act(any(), any(), any(), any(), anyBoolean(), any());
        verify(acts, never()).click(any(), any(), any(), any(), anyBoolean());
    }


    @Test
    @DisplayName("약관과 결제 단추를 묶어 사람에게 넘기려 하면 하나도 하지 않고, 사용자가 직접 결제하겠다고 한 때와 결제까지 맡긴 때의 할 일을 나눠 알린다")
    void handsPaymentButtonAlone() {
        assertThat(tools.act(caller, List.of(PageStep.click("e1"), PageStep.click("e3")), true, false, null, MONEY).toString())
            .contains("handoff_alone_required", "사용자가 직접 결제하겠다고 했거나 분명하지 않으면 제출하지 않고", "order 에 화면의 주문 요약을 넣어", "결제까지 맡긴 구매이면 handoff_required 를 빼고").doesNotContain("page_changed");
        verify(acts, never()).assigned(any(), any(), any(), any(), any(), any());
        verify(acts, never()).act(any(), any(), any(), any(), anyBoolean(), any());
    }


    @Test
    @DisplayName("두 번째로 읽는 사이 사람이 화면을 넘겨받으면 서버 오류로 끝내지 않고, 하지 않았다고 알린다")
    void stopsWhenPersonTakesOverBetweenReads() {
        when(tabs.readAssigned(any(), any(), any(), any(), any(), any())).thenThrow(new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "held"));

        assertThat(tools.act(caller, AGREE, false, false, null, MONEY).toString()).contains(RESOURCES.text(BrowserToolText.DONE_NOT_READ)).doesNotContain("page_changed", "\"done\":1");
        assertThat(tools.click(caller, "e1").toString()).contains(RESOURCES.text(BrowserToolText.DONE_NOT_CLICKED)).doesNotContain("page_changed", "\"done\":1");
        verify(acts, never()).assigned(any(), any(), any(), any(), any(), any());
        verify(acts, never()).act(any(), any(), any(), any(), anyBoolean(), any());
    }


    @Test
    @DisplayName("비서가 구매나 결제 단추라고 적은 요소는 주문서에서 purchase 없이 누르지 않는다")
    void refusesElementToldAsPurchase() {
        for (MoneyPress told : List.of(new MoneyPress(MoneyPress.Kind.NONE, true, "주문한다"), new MoneyPress(MoneyPress.Kind.PAYMENT, false, "결제한다"))) {
            assertThat(tools.act(caller, AGREE, false, false, null, told).toString()).contains("purchase_required").doesNotContain("\"done\":1");
        }
        verify(acts, never()).assigned(any(), any(), any(), any(), any(), any());
        verify(acts, never()).act(any(), any(), any(), any(), anyBoolean(), any());
    }


    @Test
    @DisplayName("비서가 읽은 뒤 약관의 이름이 정말 바뀌었으면 지금처럼 누르지 않고 화면이 바뀌었다고 알린다")
    void reportsRealChange() {
        shows(true, "[선택] 광고 수신 동의");

        for (String told : List.of(tools.act(caller, AGREE, false, false, null, MONEY).toString(), tools.click(caller, "e1").toString(), tools.purchase(caller, AGREE, MONEY).toString())) {
            assertThat(told).contains("page_changed");
        }
        verify(acts, never()).assigned(any(), any(), any(), any(), any(), any());
        verify(acts, never()).act(any(), any(), any(), any(), anyBoolean(), any());
    }


    @Test
    @DisplayName("주문서가 아닌 맡은 구매 화면의 묶음 조작도 purchase 를 붙였는지에 따라 화면이 바뀌었다고 하지 않는다")
    void actsOnOrdinaryPageOfPurchaseTab() {
        shows(false, "선물 포장");
        tools.read(caller);
        List<PageStep> both = List.of(PageStep.click("e1"), PageStep.click("e2"));

        assertThat(tools.act(caller, both, false, false, null, MONEY).get("isError")).isEqualTo(false);

        verify(acts).act(any(), any(), any(), eq(both), eq(false), any());
    }


    /** 일반 읽기는 끼워진 결제 화면을 합치지 않고, 구매용 읽기만 {@code frame} 화면의 결제 수단과 결제 단추를 담는다. */
    private void showsFramed(String frame) {
        when(tabs.read(any(), any(), any())).thenReturn(framed(null));
        when(tabs.readAssigned(any(), any(), any(), any(), any(), any())).thenReturn(framed(frame));
    }


    private static ScreenRead framed(String frame) {
        boolean assigned = frame != null;
        List<Map<String, Object>> elements = new ArrayList<>(List.of(element("e1", "input", "[필수] 약관 동의", true, false, assigned)));
        if (assigned) {
            elements.add(element(frame + "e1", "input", "신용카드", true, false, true));
            elements.add(element(frame + "e2", "button", "16,000원 결제하기", false, false, true));
        }
        return new ScreenRead("T1", new PageRead(PageReadStatus.OK, "shop.example.com", "주문서", "", false, elements, false, "S1", "", false, false, "", ""),
            null, "https://shop.example.com/order", "1");
    }


    @Test
    @DisplayName("승인받은 주문서에 끼워진 결제 화면의 요소는 purchase 없이 누르지 않고, 화면이 바뀌었다는 답 대신 purchase 로 누르는 방법을 알린다")
    void framedElementsNeedPurchase() {
        showsFramed("f7");
        tools.read(caller);
        for (String ref : List.of("f7e1", "f7e2")) {
            List<PageStep> press = List.of(PageStep.click(ref));
            for (String told : List.of(tools.act(caller, press, false, false, null, MONEY).toString(), tools.click(caller, ref).toString(),
                tools.act(caller, List.of(PageStep.click("e1"), press.getFirst()), false, false, null, MONEY).toString())) {
                assertThat(told).contains("purchase_required", "purchase=true", "submission").doesNotContain("page_changed");
            }
        }
        verify(acts, never()).assigned(any(), any(), any(), any(), any(), any());
        verify(acts, never()).act(any(), any(), any(), any(), anyBoolean(), any());
        verify(acts, never()).click(any(), any(), any(), any(), anyBoolean());

        List<PageStep> method = List.of(PageStep.click("f7e1"));
        assertThat(tools.purchase(caller, method, MONEY).toString()).contains("\"done\":1");
        pressed(1, method);
    }


    @Test
    @DisplayName("끼워진 결제 단추라고 비서가 적으면 제출 내용 없이는 purchase 를 붙여도 누르지 않고, 끼워진 화면이 바뀌었으면 다시 읽게 한다")
    void framedPaymentNeedsSubmission() {
        showsFramed("f7");
        tools.read(caller);
        List<PageStep> pay = List.of(PageStep.click("f7e2"));
        assertThat(tools.purchase(caller, pay, new MoneyPress(MoneyPress.Kind.PAYMENT, false, "결제한다")).toString()).contains("purchase_submission_required");

        showsFramed("f8");
        assertThat(tools.purchase(caller, pay, MONEY).toString()).contains("page_changed");
        assertThat(tools.act(caller, pay, false, false, null, MONEY).toString()).contains("page_changed");
        verify(acts, never()).assigned(any(), any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("사용자가 직접 결제하겠다고 하면 끼워진 결제 단추 하나도 누르지 않고 그 앞에서 넘긴다")
    void handsFramedPaymentButton() {
        showsFramed("f7");
        tools.read(caller);
        List<PageStep> pay = List.of(PageStep.click("f7e2"));
        when(acts.act(any(), any(), any(), any(), anyBoolean(), any())).thenReturn(new PageActResult(PageActStatus.HANDED_OFF, 0, "T1"));

        tools.act(caller, pay, true, true, null, MONEY);

        verify(acts).act(any(), any(), any(), eq(List.of()), eq(true), any());
        verify(acts, never()).assigned(any(), any(), any(), any(), any(), any());
    }


    /** 다른 일이 쓰지 않아 바로 차례를 받는 브라우저다. */
    private static BrowserTurnRequests grantedTurns() {
        BrowserTurnRequests turns = mock(BrowserTurnRequests.class);
        when(turns.request(any())).thenReturn(BrowserTurnAnswer.GRANTED);
        when(turns.interrupted(any())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.HANDED, 0));
        return turns;
    }
}
