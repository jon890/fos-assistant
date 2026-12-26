package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.mcp.tool.payment.application.dto.PaymentStep;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.mcp.domain.BrowserToolText;
import com.bifos.assistant.mcp.tool.payment.application.dto.PaymentWindow;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Cover;
import com.bifos.assistant.browser.domain.BrowserScreenLink.CoverElement;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialog;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.browser.application.dto.PageActScreen;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants.Bound;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.mcp.application.port.PurchaseTabGrants.Grant;
import com.bifos.assistant.mcp.browser.application.dto.ObservedClick;
import com.bifos.assistant.mcp.browser.application.dto.PurchaseGrantDecision;
import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.BrowserTabs;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.LedActs;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.PurchaseTabGrants;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.orchestration.delegation.application.DelegationOutput;
import java.util.Optional;
import java.util.UUID;

/** 구매 탭 허락이 지키는 조건만 보는지 본다(docs/features/connectors/purchase-flow/design.md 의 「PR1 구매 탭 허락」). */
class BrowserPurchaseGrantTest {
    private static final McpBrowserTabDefinitions RESOURCES = new McpBrowserTabDefinitions();
    private final BrowserPurchaseGrant judge = new BrowserPurchaseGrant(null, mock(PurchasePreparationGrants.class), null, null, RESOURCES,
        mock(DelegationOutput.class), mock(PurchaseSubmissions.class), new BrowserToolSites());

    private static final String PRODUCT = "https://shop.example.test/products/123";
    private static final Grant GRANT = new Grant(PRODUCT, List.of("검정"), 2, List.of("https://orders.example.test/"), List.of("장바구니"));
    private static final PageRead READ = new PageRead(PageReadStatus.OK, "shop.example.test", "상품", "본문", false, List.of(
        Map.of("ref", "e1", "kind", "button", "label", "팝업 닫기"),
        Map.of("ref", "e2", "kind", "select", "label", "색상", "options", List.of("검정", "흰색 (+1,000원)")),
        Map.of("ref", "e3", "kind", "input", "label", "수량", "input_type", "text"),
        Map.of("ref", "e4", "kind", "button", "label", "구매하기", "human_only", true, "reason", "payment"),
        Map.of("ref", "e5", "kind", "button", "label", "장바구니 담기"),
        Map.of("ref", "e6", "kind", "button", "label", "리뷰 등록", "human_only", true, "reason", "publish")),
        false, "S1");
    /** 부르는 쪽이 방금 읽은 화면이다. */
    private static final PageActScreen VIEW = PageActScreen.seen(new ScreenRead("T1", READ, null), List.of());


    @Test
    @DisplayName("승인한 상품의 옵션과 수량은 받고 마지막 결제는 거절한다")
    void grantsApprovedSteps() {
        PurchaseGrantDecision decision = judge.judge(GRANT, PRODUCT + "?NaPm=ct", READ, List.of(
            PageStep.select("e2", "검정"), PageStep.type("e3", "2")));
        assertThat(decision.granted()).isTrue();
        assertThat(decision.refusal()).isNull();
        assertThat(status(judge.judge(GRANT, PRODUCT, READ, List.of(PageStep.click("e4"))))).isEqualTo("purchase_human_only");
        assertThat(judge.judge(GRANT, PRODUCT, READ, List.of(PageStep.click("e1"))).allowHuman()).isFalse();
    }


    @Test
    @DisplayName("주문서 주소는 어떤 조작도 거절하고, 다른 상품 주소는 허락 없이 지금처럼 카드로 간다")
    void refusesCheckoutAndSkipsOtherPages() {
        assertThat(status(judge.judge(GRANT, "https://orders.example.test/sheet/1", READ, List.of(PageStep.click("e1")))))
            .isEqualTo("purchase_checkout_page");
        assertThat(judge.judge(GRANT, "https://shop.example.test/products/999", READ, List.of(PageStep.click("e1"))))
            .isEqualTo(PurchaseGrantDecision.NONE);
        assertThat(judge.judge(GRANT, null, READ, List.of(PageStep.click("e1")))).isEqualTo(PurchaseGrantDecision.NONE);
    }


    @Test
    @DisplayName("승인과 다른 옵션 고르기와 수량 글자, 피할 이름의 단추, 결제가 아닌 사람 몫 단추와 마지막이 아닌 구매하기는 거절한다")
    void refusesOutsideApproval() {
        assertThat(status(judge.judge(GRANT, PRODUCT, READ, List.of(PageStep.select("e2", "흰색 (+1,000원)")))))
            .isEqualTo("purchase_option");
        assertThat(status(judge.judge(GRANT, PRODUCT, READ, List.of(PageStep.type("e3", "3"))))).isEqualTo("purchase_quantity");
        Grant sized = new Grant(PRODUCT, List.of("L"), 2, GRANT.checkoutPages(), GRANT.avoidLabels());
        PageRead sizes = new PageRead(PageReadStatus.OK, "shop.example.test", "상품", "본문", false, List.of(
            Map.of("ref", "e1", "kind", "select", "label", "사이즈", "options", List.of("XL", "L (+1,000원)"))), false, "S2");
        assertThat(status(judge.judge(sized, PRODUCT, sizes, List.of(PageStep.select("e1", "XL")))))
            .as("L 을 승인했으면 XL 은 부분 글자가 같아도 막는다").isEqualTo("purchase_option");
        assertThat(status(judge.judge(sized, PRODUCT, sizes, List.of(PageStep.select("e1", "L (+1,000원)"))))).isNull();
        assertThat(status(judge.judge(GRANT, PRODUCT, READ, List.of(PageStep.click("e5"))))).isEqualTo("purchase_avoided");
        assertThat(status(judge.judge(GRANT, PRODUCT, READ, List.of(PageStep.click("e6"))))).isEqualTo("purchase_human_only");
        assertThat(status(judge.judge(GRANT, PRODUCT, READ, List.of(PageStep.click("e4"), PageStep.click("e1")))))
            .isEqualTo("purchase_human_only");
    }


    @Test
    @DisplayName("사람이 시작한 실행의 허락은 같은 주소의 옵션과 수량에만 쓴다")
    void actPassesUrlAndAllowHuman() {
        PurchaseTabGrants grants = mock(PurchaseTabGrants.class);
        BrowserTabControl tabs = mock(BrowserTabControl.class);
        BrowserPageActs acts = mock(BrowserPageActs.class);
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.conversationId()).thenReturn(40L);
        CurrentUser user = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
        McpCaller caller = new McpCaller(user, execution, new McpCallContext("fos-root", "fos-root", "call_1"));
        PageActLog log = new PageActLog(new WorkLogContext(7L, null, null, null, 31L), "browser:mcp:call_1");
        var scope = caller.browserTabScope();
        when(grants.find(7L, scope, "T1")).thenReturn(Optional.of(GRANT));
        BrowserKey browserKey = caller.browserKey();
        when(tabs.list(browserKey, scope)).thenReturn(new BrowserTabs(true, List.of(new CdpTarget("T1", "상품", PRODUCT + "?NaPm=ct"))));
        when(acts.act(eq(browserKey), eq(VIEW), anyString(), any(), eq(false), eq(false), eq(PRODUCT + "?NaPm=ct"), eq(log), eq(scope)))
            .thenReturn(new PageActResult(PageActStatus.DONE, 2));
        List<PageStep> steps = List.of(PageStep.select("e2", "검정"), PageStep.type("e3", "2"));

        var preparation = mock(PurchasePreparationGrants.class);
        var gate = new BrowserPurchaseGrant(grants, preparation, tabs, acts, RESOURCES,
            mock(DelegationOutput.class), mock(PurchaseSubmissions.class), new BrowserToolSites());
        assertThat(gate.act(caller, VIEW, steps, false, log, false).orElseThrow().refused()).isTrue();
        when(preparation.allows(7L, caller.executionId(), 40L)).thenReturn(true);
        var outcome = gate.act(caller, VIEW, steps, false, log, false).orElseThrow();

        assertThat(outcome.refused()).isFalse();
        assertThat(outcome.body()).containsEntry("grant", "purchase").containsEntry("status", "done").containsEntry("done", 2);
        verify(acts).act(eq(browserKey), eq(VIEW), eq(READ.screen(List.of("e2", "e3"))), eq(steps), eq(false), eq(false), eq(PRODUCT + "?NaPm=ct"), eq(log), eq(scope));
    }


    @Test
    @DisplayName("사람이 시작한 하위 작업만 맡긴 탭에서 상품 옵션과 주문서를 다룬다")
    void shopsOnlyInAttendedConversation() {
        var grants = mock(PurchaseTabGrants.class);
        var preparation = mock(PurchasePreparationGrants.class);
        var acts = mock(BrowserPageActs.class);
        var tabs = mock(BrowserTabControl.class);
        var outputs = mock(DelegationOutput.class);
        var gate = new BrowserPurchaseGrant(grants, preparation, tabs, acts, RESOURCES, outputs, mock(PurchaseSubmissions.class), new BrowserToolSites());
        var execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(31L);
        when(execution.subtaskId()).thenReturn(88L);
        when(execution.conversationId()).thenReturn(40L);
        CurrentUser user = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
        var caller = new McpCaller(user, execution, new McpCallContext("fos-root", "fos-root", "call_1"));
        PageRead read = new PageRead(READ.status(), READ.site(), READ.title(), READ.text(), false, List.of(
            Map.of("ref", "e1", "kind", "button", "label", "구매하기", "delegatable", true),
            Map.of("ref", "e2", "kind", "select", "label", "색상", "options", List.of("검정"), "delegatable", true),
            Map.of("ref", "e3", "kind", "input", "label", "수량", "delegatable", true),
            Map.of("ref", "e4", "kind", "button", "label", "결제하기", "human_only", true, "reason", "payment")), false, "S1");
        var view = PageActScreen.seen(new ScreenRead("T1", read, null, PRODUCT, "1"), List.of());
        var steps = List.of(PageStep.click("e1"), PageStep.select("e2", "검정"), PageStep.type("e3", "2"));
        var log = new PageActLog(new WorkLogContext(7L, null, null, null, 31L), "browser:mcp:call_1");
        assertThat(gate.delegated(caller, view, steps, log).refused()).isTrue();
        when(preparation.allows(7L, 31L, 40L)).thenReturn(true);
        BrowserKey browserKey = caller.browserKey();
        when(tabs.list(browserKey, caller.browserTabScope())).thenReturn(new BrowserTabs(true, List.of(new CdpTarget("T2", "상품", PRODUCT))));
        when(grants.find(7L, caller.browserTabScope(), "T2")).thenReturn(Optional.of(GRANT));
        assertThat(gate.delegated(caller, view, steps, log).body()).containsEntry("status", "purchase_page_changed");
        when(grants.find(7L, caller.browserTabScope(), "T2")).thenReturn(Optional.empty());
        assertThat(gate.delegated(caller, view, steps, log).body()).containsEntry("status", "purchase_not_granted");
        verify(outputs).purchaseNotGranted(31L);
        when(preparation.startedPlan(31L)).thenReturn(true);
        when(preparation.usesChoice(execution)).thenReturn(true);
        assertThat(gate.delegated(caller, view, steps, log).refused()).as("새 접수는 계획 시작으로 탭을 맡기지 않는다").isTrue();
        when(preparation.usesChoice(execution)).thenReturn(false);
        when(acts.shop(eq(browserKey), eq(view), anyString(), eq(steps), eq(log), eq(null))).thenReturn(new PageActResult(PageActStatus.DONE, 3, "T1", "CHILD"));
        assertThat(gate.delegated(caller, view, steps, log).refused()).isFalse();
        assertThat(gate.delegated(caller, view, List.of(PageStep.click("e4")), log).refused()).isTrue();
        verify(acts).shop(eq(browserKey), eq(view), anyString(), eq(steps), eq(log), eq(null));
        assertThat(gate.available(caller, view.seen())).isFalse();
        assertThat(gate.available(caller, new ScreenRead("T2", read, null, PRODUCT, "1"))).isFalse();
        var child = new ScreenRead("CHILD", read, null, "https://other.example.com/new", "2");
        assertThat(gate.available(caller, child)).isTrue();
        when(preparation.startedPlan(31L)).thenReturn(false);
        assertThat(gate.available(caller, child)).isFalse();
    }


    @Test
    @DisplayName("구매를 맡긴 실행과 마지막에 결제나 인증 화면으로 읽은 탭은 확인 창이 떠도 구매와 이어진 화면으로 본다")
    void dialogKeepsPurchaseBoundary() {
        var preparation = mock(PurchasePreparationGrants.class);
        var gate = new BrowserPurchaseGrant(mock(PurchaseTabGrants.class), preparation, mock(BrowserTabControl.class), null, RESOURCES,
            mock(DelegationOutput.class), mock(PurchaseSubmissions.class), new BrowserToolSites());
        var execution = mock(AgentExecution.class);
        var caller = clickCaller(execution);

        gate.remember(caller, new ScreenRead("T1", READ, null, PRODUCT, "1"));
        assertThat(gate.purchaseRelated(caller, "T1", PRODUCT)).as("일반 화면").isFalse();

        for (boolean payment : List.of(true, false)) {
            gate.remember(caller, new ScreenRead("T1", new PageRead(PageReadStatus.OK, "shop.example.test", "주문서", "", false, List.of(), false, "S1", "",
                payment, !payment), null, PRODUCT, "1"));
            assertThat(gate.purchaseRelated(caller, "T1", PRODUCT)).isTrue();
            assertThat(gate.purchaseRelated(caller, "T2", PRODUCT)).as("다른 탭").isFalse();
        }
        when(execution.subtaskId()).thenReturn(88L);
        assertThat(gate.purchaseRelated(caller, "T2", PRODUCT)).as("구매와 무관한 맡긴 일").isFalse();
        when(preparation.startedPlan(caller.executionId())).thenReturn(true);
        assertThat(gate.purchaseRelated(caller, "T2", PRODUCT)).as("창에서 멈춘 구매 맡김이 새 실행으로 이어졌다").isTrue();
        when(preparation.startedPlan(caller.executionId())).thenReturn(false);
        when(preparation.usesChoice(execution)).thenReturn(true);
        assertThat(gate.purchaseRelated(caller, "T2", PRODUCT)).as("새 접수 방식이어도 구매를 등록하지 않은 일").isFalse();
        when(preparation.registered(execution)).thenReturn(true);
        assertThat(gate.purchaseRelated(caller, "T2", PRODUCT)).as("등록한 구매").isTrue();
    }


    @Test
    @DisplayName("등록한 구매의 결과를 받은 답과 그 구매가 쓰던 탭은 확인 창이 떠도 구매로 보고, 다른 탭이나 그 뒤 무관한 사이트로 옮긴 탭은 구매로 보지 않는다")
    void dialogFollowsRegisteredPurchaseOnly() {
        var preparation = mock(PurchasePreparationGrants.class);
        var gate = new BrowserPurchaseGrant(mock(PurchaseTabGrants.class), preparation, mock(BrowserTabControl.class), null, RESOURCES,
            mock(DelegationOutput.class), mock(PurchaseSubmissions.class), new BrowserToolSites());
        var buying = mock(AgentExecution.class);
        when(preparation.registered(buying)).thenReturn(true);
        gate.remember(clickCaller(buying), new ScreenRead("T1", READ, null, PRODUCT, "1"));
        assertThat(gate.purchaseRelated(clickCaller(buying), "NEW", PRODUCT)).as("구매가 새로 연 탭").isTrue();

        var later = mock(AgentExecution.class);
        when(later.id()).thenReturn(99L);
        when(preparation.usesChoice(later)).thenReturn(true);
        var caller = clickCaller(later);
        assertThat(gate.purchaseRelated(caller, "T1", "")).as("구매가 쓰던 탭").isTrue();
        assertThat(gate.purchaseRelated(caller, "NEW", "")).as("구매가 창에 막힌 새 탭").isTrue();
        assertThat(gate.purchaseRelated(caller, "OTHER", "")).as("구매와 무관한 탭").isFalse();
        when(preparation.afterPurchase(later, null)).thenReturn(true);
        assertThat(gate.purchaseRelated(caller, "OTHER", "")).as("구매 결과를 받은 답").isTrue();
        when(preparation.afterPurchase(later, null)).thenReturn(false);

        gate.visited(caller, "NEW", READ.site());
        gate.visited(caller, "T1", READ.site());
        assertThat(gate.purchaseRelated(caller, "NEW", "")).as("창이 닫힌 뒤 처음 읽은 사이트").isTrue();
        assertThat(gate.purchaseRelated(caller, "T1", "")).as("같은 사이트를 다시 읽음").isTrue();
        gate.visited(caller, "T1", "notice.example.test");
        assertThat(gate.purchaseRelated(caller, "T1", "")).as("무관한 사이트로 옮긴 탭").isFalse();
    }


    @Test
    @DisplayName("맡긴 구매의 단계를 다 한 뒤 늦게 뜬 확인 창도 멈춘 결과로 답해, 다시 누르지 말라는 안내가 빠지지 않는다")
    void lateDialogAfterDelegatedStepsIsRefused() {
        var preparation = mock(PurchasePreparationGrants.class);
        var acts = mock(BrowserPageActs.class);
        var execution = mock(AgentExecution.class);
        var caller = clickCaller(execution);
        var gate = new BrowserPurchaseGrant(mock(PurchaseTabGrants.class), preparation, mock(BrowserTabControl.class), acts, RESOURCES,
            mock(DelegationOutput.class), mock(PurchaseSubmissions.class), new BrowserToolSites());
        when(preparation.allows(7L, caller.executionId(), caller.originExecution().conversationId())).thenReturn(true);
        when(preparation.startedPlan(caller.executionId())).thenReturn(true);
        var read = new PageRead(READ.status(), READ.site(), READ.title(), READ.text(), false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "담기", "delegatable", true)), false, "S1");
        var view = PageActScreen.seen(new ScreenRead("T1", read, null, PRODUCT, "1"), List.of());
        var steps = List.of(PageStep.click("e1"));
        var log = new PageActLog(new WorkLogContext(7L, null, null, null, caller.executionId()), "browser:mcp:call_1");
        BrowserKey browserKey = caller.browserKey();
        when(acts.shop(eq(browserKey), eq(view), anyString(), eq(steps), eq(log), eq(null)))
            .thenReturn(new PageActResult(PageActStatus.DONE, 1, "T1", null, new PageDialogs(new PageDialog("confirm", "장바구니로 갈까요?"), List.of())));

        var outcome = gate.delegated(caller, view, steps, log);

        assertThat(outcome.body()).containsEntry("status", "dialog_open").containsEntry("done", 1);
        assertThat(outcome.refused()).as("성공으로 답하면 구매용 다음 행동 안내가 빠진다").isTrue();
        assertThat(outcome.nextTab()).isEqualTo("T1");
    }


    @Test
    @DisplayName("덮은 요소의 단추 번호는 비서가 마지막으로 읽은 화면에서도 같은 단추일 때만 주고, 읽은 뒤에 뜬 팝업이면 번호를 빼서 옛 화면의 다른 단추를 누르지 않게 한다")
    void coverRefsFollowLastRead() {
        var caller = clickCaller(mock(AgentExecution.class));
        var gate = new BrowserPurchaseGrant(mock(PurchaseTabGrants.class), mock(PurchasePreparationGrants.class), mock(BrowserTabControl.class),
            mock(BrowserPageActs.class), RESOURCES, mock(DelegationOutput.class), mock(PurchaseSubmissions.class), new BrowserToolSites());
        var cover = new Cover("dialog", "오늘의 광고", List.of(new CoverElement("e1", "button", "닫기"), new CoverElement("e2", "link", "자세히 보기")));
        assertThat(gate.shown(caller, cover)).as("읽은 화면이 없다").isEqualTo(cover.withoutRefs());

        gate.remember(caller, new ScreenRead("T1", new PageRead(READ.status(), READ.site(), READ.title(), READ.text(), false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "닫기"), Map.of("ref", "e2", "kind", "link", "label", "자세히 보기")), false, "S1"), null, PRODUCT, "1"));
        assertThat(gate.shown(caller, cover)).isEqualTo(cover);

        gate.remember(caller, new ScreenRead("T1", new PageRead(READ.status(), READ.site(), READ.title(), READ.text(), false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "닫기"), Map.of("ref", "e2", "kind", "button", "label", "더보기")), false, "S1"), null, PRODUCT, "1"));
        assertThat(gate.shown(caller, cover)).as("하나라도 다른 단추를 가리키면 모두 뺀다").isEqualTo(cover.withoutRefs());
    }


    @Test
    @DisplayName("맡긴 구매의 단추를 팝업이 덮었으면 덮은 요소를 알리고, 닫은 뒤 덮임 표시만 사라진 원래 단추는 같은 요소로 본다")
    void delegatedStepUnderCover() {
        var preparation = mock(PurchasePreparationGrants.class);
        var acts = mock(BrowserPageActs.class);
        var execution = mock(AgentExecution.class);
        var caller = clickCaller(execution);
        var gate = new BrowserPurchaseGrant(mock(PurchaseTabGrants.class), preparation, mock(BrowserTabControl.class), acts, RESOURCES,
            mock(DelegationOutput.class), mock(PurchaseSubmissions.class), new BrowserToolSites());
        when(preparation.allows(7L, caller.executionId(), caller.originExecution().conversationId())).thenReturn(true);
        when(preparation.startedPlan(caller.executionId())).thenReturn(true);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("ref", "e1");
        row.put("kind", "button");
        row.put("label", "담기");
        row.put("delegatable", true);
        Map<String, Object> hiddenRow = new LinkedHashMap<>(row);
        hiddenRow.put("pressable", false);
        hiddenRow.put("blocked_by", "covered");
        var hidden = new PageRead(READ.status(), READ.site(), READ.title(), READ.text(), false, List.of(hiddenRow), false, "S1");
        var shown = new PageRead(READ.status(), READ.site(), READ.title(), READ.text(), false, List.of(row), false, "S1");
        var view = PageActScreen.seen(new ScreenRead("T1", hidden, null, PRODUCT, "1"), List.of());
        gate.remember(caller, view.seen());
        assertThat(gate.stale(caller, new ScreenRead("T1", shown, null, PRODUCT, "1"), List.of("e1"))).isFalse();

        var cover = new Cover("dialog", "오늘의 광고", List.of(new CoverElement("e7", "button", "닫기")));
        BrowserKey browserKey = caller.browserKey();
        when(acts.shop(eq(browserKey), eq(view), anyString(), any(), any(), eq(null))).thenReturn(PageActResult.covered(0, "T1", null, cover));

        var outcome = gate.delegated(caller, view, List.of(PageStep.click("e1")), mock(PageActLog.class));

        assertThat(outcome.refused()).isTrue();
        assertThat(outcome.body()).as("읽은 뒤에 뜬 팝업이라 번호를 주지 않는다")
            .containsEntry("status", "covered").containsEntry("covered_by", cover.withoutRefs()).containsKey("covered_by_notice");
    }


    @Test
    @DisplayName("앞 단계가 새 창을 연 뒤 다음 단추가 덮였으면 구매 허락이 새 창을 따라가고, 덮인 창의 단추 번호는 주지 않는다")
    void coveredAfterOpeningTabMovesGrant() {
        var preparation = mock(PurchasePreparationGrants.class);
        var acts = mock(BrowserPageActs.class);
        var caller = clickCaller(mock(AgentExecution.class));
        var gate = new BrowserPurchaseGrant(mock(PurchaseTabGrants.class), preparation, mock(BrowserTabControl.class), acts, RESOURCES,
            mock(DelegationOutput.class), mock(PurchaseSubmissions.class), new BrowserToolSites());
        when(preparation.allows(7L, caller.executionId(), caller.originExecution().conversationId())).thenReturn(true);
        when(preparation.startedPlan(caller.executionId())).thenReturn(true);
        var read = new PageRead(READ.status(), READ.site(), READ.title(), READ.text(), false, List.of(
            Map.of("ref", "e1", "kind", "button", "label", "담기", "delegatable", true),
            Map.of("ref", "e2", "kind", "button", "label", "주문서", "delegatable", true),
            Map.of("ref", "e7", "kind", "button", "label", "닫기")), false, "S1");
        var view = PageActScreen.seen(new ScreenRead("T1", read, null, PRODUCT, "1"), List.of());
        gate.remember(caller, view.seen());
        var cover = new Cover("dialog", "오늘의 광고", List.of(new CoverElement("e7", "button", "닫기")));
        BrowserKey browserKey = caller.browserKey();
        when(acts.shop(eq(browserKey), eq(view), anyString(), any(), any(), eq(null))).thenReturn(PageActResult.covered(1, "T1", "CHILD", cover));

        var outcome = gate.delegated(caller, view, List.of(PageStep.click("e1"), PageStep.click("e2")), mock(PageActLog.class));

        assertThat(outcome.nextTab()).isEqualTo("CHILD");
        assertThat(outcome.body()).containsEntry("status", "covered").containsEntry("done", 1).containsEntry("covered_by", cover.withoutRefs());
        assertThat(gate.available(caller, new ScreenRead("CHILD", read, null, "https://orders.example.test/new", "2"))).isTrue();
        assertThat(gate.available(caller, view.seen())).as("옛 창에는 허락이 남지 않는다").isFalse();
    }


    @Test
    @DisplayName("맡긴 구매를 하다 확인 창이 뜨면 다시 누르지 말고 사람이 고르게 하라는 결과이고, 두 번 읽는 동안 닫은 알림창의 글도 잃지 않는다")
    void purchaseCarriesDialogs() {
        var tabs = mock(BrowserTabControl.class);
        var acts = mock(BrowserPageActs.class);
        var preparation = mock(PurchasePreparationGrants.class);
        var execution = mock(AgentExecution.class);
        var caller = clickCaller(execution);
        var gate = new BrowserPurchaseGrant(null, preparation, tabs, acts, RESOURCES, mock(DelegationOutput.class), mock(PurchaseSubmissions.class), new BrowserToolSites());
        when(preparation.usesChoice(execution)).thenReturn(true);
        when(preparation.allows(7L, caller.executionId(), caller.originExecution().conversationId())).thenReturn(true);
        BrowserKey browserKey = caller.browserKey();
        when(tabs.screenSince(browserKey)).thenReturn(Optional.of(Instant.EPOCH));
        when(preparation.bind(execution, "T1", Instant.EPOCH, "S1", true)).thenReturn(Optional.of(new Bound(null, 1L, "T1", Instant.EPOCH, "S1")));
        var seen = new ScreenRead("T1", new PageRead(PageReadStatus.OK, "shop.example.test", "상품", "", false, List.of(), false, "S1", "S1", false, false),
            null, PRODUCT, "1");
        when(tabs.readAssigned(eq(browserKey), any(), any(), eq("T1"), eq(Instant.EPOCH), any())).thenReturn(seen.with(alert("둘째")));

        assertThat(gate.assignedRead(caller, seen.with(alert("첫째")), List.of(), null).dialogs().closed()).extracting(PageDialog::message)
            .containsExactly("첫째", "둘째");

        // 이어 읽을 위치를 다시 읽기에 넘기고, 다음 위치는 버린 앞 읽기가 아니라 돌려준 읽기의 것이다
        String place = "0a1b2c3d-19990";
        when(tabs.readAssigned(eq(browserKey), any(), any(), eq("T1"), eq(Instant.EPOCH), eq(place)))
            .thenReturn(rest(seen, new ScreenRead.TextRest("0a1b2c3d-39980", false, false)));
        var thrown = rest(seen, new ScreenRead.TextRest("ffffffff-19990", true, false));
        assertThat(gate.assignedRead(caller, thrown, List.of(), place).textRest()).isEqualTo(new ScreenRead.TextRest("0a1b2c3d-39980", false, false));
    }


    private static ScreenRead rest(ScreenRead seen, ScreenRead.TextRest rest) {
        return new ScreenRead(seen.tabId(), seen.read(), null, seen.documentUrl(), seen.documentOpened(), null, PageDialogs.NONE, rest);
    }


    @Test
    @DisplayName("맡긴 구매의 제출 단추를 누르다 확인 창이 뜨면 보낸 것으로 적고 다시 누르지 말라고 하며, 누르기 전에 떴으면 보내지 않은 것으로 적는다")
    void submitUnderDialogCountsAsSent() {
        var submissions = mock(PurchaseSubmissions.class);
        var tabs = mock(BrowserTabControl.class);
        var acts = mock(BrowserPageActs.class);
        var preparation = mock(PurchasePreparationGrants.class);
        var execution = mock(AgentExecution.class);
        var caller = clickCaller(execution);
        var gate = new BrowserPurchaseGrant(null, preparation, tabs, acts, RESOURCES, mock(DelegationOutput.class), submissions, new BrowserToolSites());
        var order = new PurchaseSubmissions.Order(UUID.randomUUID(), 1L, "상품", "가게", List.of(), List.of(), 1, 0, "카드", "집", 1000, 1000, false);
        var bound = new Bound(order.offerId(), 1L, "T1", Instant.EPOCH, "S1");
        var claim = new PurchaseSubmissions.Claim(1L, UUID.randomUUID());
        when(preparation.usesChoice(execution)).thenReturn(true);
        when(preparation.allows(7L, caller.executionId(), caller.originExecution().conversationId())).thenReturn(true);
        BrowserKey browserKey = caller.browserKey();
        when(tabs.screenSince(browserKey)).thenReturn(Optional.of(Instant.EPOCH));
        when(preparation.bind(eq(execution), eq("T1"), eq(Instant.EPOCH), eq("S1"), anyBoolean())).thenReturn(Optional.of(bound));
        when(submissions.claim(execution, bound, order)).thenReturn(Optional.of(claim));
        var seen = new ScreenRead("T1", new PageRead(PageReadStatus.OK, "shop.example.test", "주문서", "", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "주문하기", "delegatable", true)), false, "S1", "", true, false), null, PRODUCT, "1");
        gate.remember(caller, seen);
        var confirm = new PageDialogs(new PageDialog("confirm", "주문할까요?"), List.of());
        when(acts.assigned(any(), any(), any(), any(), any(), any(), any()))
            .thenReturn(new PageActResult(PageActStatus.STOPPED, 0, "T1").with(confirm))
            .thenReturn(new PageActResult(PageActStatus.SCREEN_CHANGED, 0, "T1").with(confirm));

        var pressed = gate.submit(caller, PageActScreen.seen(seen, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order, next -> null);

        assertThat(pressed.body()).containsEntry("status", "checking_orders").containsKeys("open_dialog", "open_dialog_notice");
        assertThat(pressed.body().get("message").toString()).contains("다시 누르지 않는다");
        verify(submissions).sent(execution, claim, null);
        verify(submissions, never()).notSent(any(), any());

        gate.submit(caller, PageActScreen.seen(seen, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order, next -> null);
        verify(submissions).notSent(execution, claim);

        when(acts.assigned(any(), any(), any(), any(), any(), any(), any())).thenReturn(new PageActResult(PageActStatus.PAGE_WAITING, 0, "T1"));
        var waiting = gate.submit(caller, PageActScreen.seen(seen, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order, next -> null);
        assertThat(waiting.body()).containsEntry("status", "page_waiting");
        assertThat(waiting.body().get("message").toString()).contains("이번 조작은 하지 않았다", "아직 답하지 않아");
        verify(submissions, times(2)).notSent(execution, claim);

        when(acts.assigned(any(), any(), any(), any(), any(), any(), any())).thenReturn(new PageActResult(PageActStatus.DONE, 1, "T1").with(alert("쿠폰을 적용했습니다")));
        var unread = gate.submit(caller, PageActScreen.seen(seen, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order,
            next -> ScreenRead.failed(PageReadStatus.PAGE_CHANGED).with(alert("결제에 실패했습니다")));
        assertThat(unread.body()).as("뒤 읽기가 실패해도 결제가 안 된 까닭이 남는다").containsEntry("status", "checking_orders")
            .containsEntry("closed_alerts", List.of("쿠폰을 적용했습니다", "결제에 실패했습니다"));

        when(acts.assigned(any(), any(), any(), any(), any(), any(), any())).thenReturn(new PageActResult(PageActStatus.TAKEN_OVER, 0, "T1").with(confirm));
        var taken = gate.submit(caller, PageActScreen.seen(seen, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order, next -> null);
        assertThat(taken.body().get("message").toString()).as("이미 사람이 쥐었다").doesNotContain("직접 할게요");
    }


    @Test
    @DisplayName("사용자의 다른 구매가 제출 중이면 결제 단추를 누르지 않고, 잠시 뒤 다시 누르라는 결과를 비서에게 준다")
    void waitsWhileAnotherPurchaseIsSubmitting() {
        var submissions = mock(PurchaseSubmissions.class);
        var tabs = mock(BrowserTabControl.class);
        var acts = mock(BrowserPageActs.class);
        var preparation = mock(PurchasePreparationGrants.class);
        var execution = mock(AgentExecution.class);
        var caller = clickCaller(execution);
        var gate = new BrowserPurchaseGrant(null, preparation, tabs, acts, RESOURCES, mock(DelegationOutput.class), submissions, new BrowserToolSites());
        var order = new PurchaseSubmissions.Order(UUID.randomUUID(), 1L, "상품", "가게", List.of(), List.of(), 1, 0, "카드", "집", 1000, 1000, false);
        var bound = new Bound(order.offerId(), 1L, "T1", Instant.EPOCH, "S1");
        when(preparation.usesChoice(execution)).thenReturn(true);
        when(preparation.allows(7L, caller.executionId(), caller.originExecution().conversationId())).thenReturn(true);
        BrowserKey browserKey = caller.browserKey();
        when(tabs.screenSince(browserKey)).thenReturn(Optional.of(Instant.EPOCH));
        when(preparation.bind(eq(execution), eq("T1"), eq(Instant.EPOCH), eq("S1"), anyBoolean())).thenReturn(Optional.of(bound));
        when(submissions.claim(execution, bound, order)).thenThrow(new PurchaseSubmissions.AnotherSubmitting());
        var seen = new ScreenRead("T1", new PageRead(PageReadStatus.OK, "shop.example.test", "주문서", "", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "주문하기", "delegatable", true)), false, "S1", "", true, false), null, PRODUCT, "1");
        gate.remember(caller, seen);

        var outcome = gate.submit(caller, PageActScreen.seen(seen, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order, next -> null);

        assertThat(outcome.refused()).isTrue();
        assertThat(outcome.body()).containsEntry("status", "another_purchase_submitting");
        verify(acts, never()).assigned(any(), any(), any(), any(), any(), any(), any());
        verify(submissions, never()).sent(any(), any(), any());
        verify(submissions, never()).notSent(any(), any());
    }


    @Test
    @DisplayName("주문 제출 단추가 덮여 한 단계도 못 했다는 답이어도 보내지 않은 것으로 적지 않고 주문 내역부터 확인하게 한다")
    void coveredSubmitCountsAsSent() {
        var submissions = mock(PurchaseSubmissions.class);
        var tabs = mock(BrowserTabControl.class);
        var acts = mock(BrowserPageActs.class);
        var preparation = mock(PurchasePreparationGrants.class);
        var execution = mock(AgentExecution.class);
        var caller = clickCaller(execution);
        var gate = new BrowserPurchaseGrant(null, preparation, tabs, acts, RESOURCES, mock(DelegationOutput.class), submissions, new BrowserToolSites());
        var order = new PurchaseSubmissions.Order(UUID.randomUUID(), 1L, "상품", "가게", List.of(), List.of(), 1, 0, "카드", "집", 1000, 1000, false);
        var bound = new Bound(order.offerId(), 1L, "T1", Instant.EPOCH, "S1");
        var claim = new PurchaseSubmissions.Claim(1L, UUID.randomUUID());
        when(preparation.usesChoice(execution)).thenReturn(true);
        when(preparation.allows(7L, caller.executionId(), caller.originExecution().conversationId())).thenReturn(true);
        BrowserKey browserKey = caller.browserKey();
        when(tabs.screenSince(browserKey)).thenReturn(Optional.of(Instant.EPOCH));
        when(preparation.bind(eq(execution), eq("T1"), eq(Instant.EPOCH), eq("S1"), anyBoolean())).thenReturn(Optional.of(bound));
        when(submissions.claim(execution, bound, order)).thenReturn(Optional.of(claim));
        var seen = new ScreenRead("T1", new PageRead(PageReadStatus.OK, "shop.example.test", "주문서", "", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "주문하기", "delegatable", true)), false, "S1", "", true, false), null, PRODUCT, "1");
        gate.remember(caller, seen);
        when(acts.assigned(any(), any(), any(), any(), any(), any(), any()))
            .thenReturn(PageActResult.covered(0, "T1", null, new Cover("dialog", "쿠폰 안내", List.of())));

        var outcome = gate.submit(caller, PageActScreen.seen(seen, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order, next -> null);

        assertThat(outcome.body()).containsEntry("status", "checking_orders");
        verify(submissions).sent(execution, claim, null);
        verify(submissions, never()).notSent(any(), any());
    }


    @Test
    @DisplayName("브라우저가 꺼졌거나 탭과 주소, 기록이 막혀 제출 단추를 누르지 못한 것이 확실하면 보내지 않은 것으로 적고 그 까닭을 답한다")
    void unpressedSubmitCountsAsNotSent() {
        var submissions = mock(PurchaseSubmissions.class);
        var tabs = mock(BrowserTabControl.class);
        var acts = mock(BrowserPageActs.class);
        var preparation = mock(PurchasePreparationGrants.class);
        var execution = mock(AgentExecution.class);
        var caller = clickCaller(execution);
        var gate = new BrowserPurchaseGrant(null, preparation, tabs, acts, RESOURCES, mock(DelegationOutput.class), submissions, new BrowserToolSites());
        var order = new PurchaseSubmissions.Order(UUID.randomUUID(), 1L, "상품", "가게", List.of(), List.of(), 1, 0, "카드", "집", 1000, 1000, false);
        var bound = new Bound(order.offerId(), 1L, "T1", Instant.EPOCH, "S1");
        var claim = new PurchaseSubmissions.Claim(1L, UUID.randomUUID());
        when(preparation.usesChoice(execution)).thenReturn(true);
        when(preparation.allows(7L, caller.executionId(), caller.originExecution().conversationId())).thenReturn(true);
        BrowserKey browserKey = caller.browserKey();
        when(tabs.screenSince(browserKey)).thenReturn(Optional.of(Instant.EPOCH));
        when(preparation.bind(eq(execution), eq("T1"), eq(Instant.EPOCH), eq("S1"), anyBoolean())).thenReturn(Optional.of(bound));
        when(submissions.claim(execution, bound, order)).thenReturn(Optional.of(claim));
        var seen = new ScreenRead("T1", new PageRead(PageReadStatus.OK, "shop.example.test", "주문서", "", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "주문하기", "delegatable", true)), false, "S1", "", true, false), null, PRODUCT, "1");
        gate.remember(caller, seen);
        var refused = List.of(PageActStatus.BROWSER_STOPPED, PageActStatus.UNKNOWN_TAB, PageActStatus.NON_PUBLIC_ADDRESS, PageActStatus.NOT_LOGGED,
            PageActStatus.PAGE_CHANGED);
        for (var status : refused) {
            clearInvocations(submissions);
            when(acts.assigned(eq(browserKey), any(), any(), any(), any(), any(), any())).thenReturn(new PageActResult(status, 0, "T1"));

            var outcome = gate.submit(caller, PageActScreen.seen(seen, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order, next -> null);

            assertThat(outcome.refused()).as(status.name()).isTrue();
            assertThat(outcome.body()).as(status.name()).containsEntry("status", status.name().toLowerCase(Locale.ROOT)).containsEntry("done", 0);
            verify(submissions).notSent(execution, claim);
            verify(submissions, never()).sent(any(), any(), any());
        }
    }


    @Test
    @DisplayName("사람이 브라우저를 쥐고 있어 제출 단추를 누르지 못하면 보내지 않은 것으로 적고, 누른 뒤나 응답을 잃은 실패는 보낸 것으로 적는다")
    void heldSubmitCountsAsNotSent() {
        var submissions = mock(PurchaseSubmissions.class);
        var tabs = mock(BrowserTabControl.class);
        var acts = mock(BrowserPageActs.class);
        var preparation = mock(PurchasePreparationGrants.class);
        var execution = mock(AgentExecution.class);
        var caller = clickCaller(execution);
        var gate = new BrowserPurchaseGrant(null, preparation, tabs, acts, RESOURCES, mock(DelegationOutput.class), submissions, new BrowserToolSites());
        var order = new PurchaseSubmissions.Order(UUID.randomUUID(), 1L, "상품", "가게", List.of(), List.of(), 1, 0, "카드", "집", 1000, 1000, false);
        var bound = new Bound(order.offerId(), 1L, "T1", Instant.EPOCH, "S1");
        var claim = new PurchaseSubmissions.Claim(1L, UUID.randomUUID());
        when(preparation.usesChoice(execution)).thenReturn(true);
        when(preparation.allows(7L, caller.executionId(), caller.originExecution().conversationId())).thenReturn(true);
        BrowserKey browserKey = caller.browserKey();
        when(tabs.screenSince(browserKey)).thenReturn(Optional.of(Instant.EPOCH));
        when(preparation.bind(eq(execution), eq("T1"), eq(Instant.EPOCH), eq("S1"), anyBoolean())).thenReturn(Optional.of(bound));
        when(submissions.claim(execution, bound, order)).thenReturn(Optional.of(claim));
        var seen = new ScreenRead("T1", new PageRead(PageReadStatus.OK, "shop.example.test", "주문서", "", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "주문하기", "delegatable", true)), false, "S1", "", true, false), null, PRODUCT, "1");
        gate.remember(caller, seen);
        var held = new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "held");
        when(acts.assigned(eq(browserKey), any(), any(), any(), any(), any(), any())).thenThrow(held);
        assertThatThrownBy(() -> gate.submit(caller, PageActScreen.seen(seen, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order,
            next -> null)).isSameAs(held);
        verify(submissions).notSent(execution, claim);
        verify(submissions, never()).sent(any(), any(), any());

        clearInvocations(submissions);
        doReturn(new PageActResult(PageActStatus.DONE, 1, "T1")).when(acts).assigned(eq(browserKey), any(), any(), any(), any(), any(), any());
        assertThatThrownBy(() -> gate.submit(caller, PageActScreen.seen(seen, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order,
            next -> {
                throw held;
            })).as("누른 뒤 화면을 읽다 사람이 쥐었다").isSameAs(held);
        verify(submissions).sent(execution, claim, null);

        clearInvocations(submissions);
        doThrow(new IllegalStateException("page act failed")).when(acts).assigned(eq(browserKey), any(), any(), any(), any(), any(), any());
        assertThatThrownBy(() -> gate.submit(caller, PageActScreen.seen(seen, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order,
            next -> null)).as("응답을 잃었다").isInstanceOf(IllegalStateException.class);
        verify(submissions).sent(execution, claim, null);

        clearInvocations(submissions);
        doReturn(new PageActResult(PageActStatus.TAKEN_OVER, 0, "T1")).when(acts).assigned(eq(browserKey), any(), any(), any(), any(), any(), any());
        gate.submit(caller, PageActScreen.seen(seen, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order, next -> null);
        verify(submissions).sent(execution, claim, null);
        verify(submissions, never()).notSent(any(), any());
    }


    @Test
    @DisplayName("맡긴 구매를 하는 동안 사람이 가져갔으면 확인 창이 떠 있어도 taken_over 로 끝난다")
    void takenOverWinsOverDialog() {
        var acts = mock(BrowserPageActs.class);
        var tabs = mock(BrowserTabControl.class);
        var preparation = mock(PurchasePreparationGrants.class);
        var execution = mock(AgentExecution.class);
        var caller = clickCaller(execution);
        var gate = new BrowserPurchaseGrant(null, preparation, tabs, acts, RESOURCES, mock(DelegationOutput.class), mock(PurchaseSubmissions.class), new BrowserToolSites());
        when(preparation.usesChoice(execution)).thenReturn(true);
        when(preparation.allows(7L, caller.executionId(), caller.originExecution().conversationId())).thenReturn(true);
        BrowserKey browserKey = caller.browserKey();
        when(tabs.screenSince(browserKey)).thenReturn(Optional.of(Instant.EPOCH));
        when(preparation.bind(eq(execution), eq("T1"), eq(Instant.EPOCH), eq("S1"), anyBoolean()))
            .thenReturn(Optional.of(new Bound(null, 1L, "T1", Instant.EPOCH, "S1")));
        var seen = new ScreenRead("T1", new PageRead(PageReadStatus.OK, "shop.example.test", "상품", "", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "담기", "delegatable", true)), false, "S1", "", false, false), null, PRODUCT, "1");
        gate.remember(caller, seen);
        when(acts.assigned(any(), any(), any(), any(), any(), any(), any())).thenReturn(new PageActResult(PageActStatus.TAKEN_OVER, 1, "T1")
            .with(new PageDialogs(new PageDialog("confirm", "주문할까요?"), List.of(new PageDialog("alert", "품절 임박")))));

        var outcome = gate.delegated(caller, PageActScreen.seen(seen, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class));

        assertThat(outcome.refused()).isTrue();
        assertThat(outcome.body()).containsEntry("status", "taken_over").containsEntry("done", 1).containsEntry("closed_alerts", List.of("품절 임박"))
            .doesNotContainKey("open_dialog");
        assertThat(outcome.nextTab()).as("사람이 쥔 화면을 다시 읽지 않는다").isNull();
    }


    private static PageDialogs alert(String message) {
        return new PageDialogs(null, List.of(new PageDialog("alert", message)));
    }


    @Test
    @DisplayName("구매 탭 허락이 있는 상품에서만 스크립트 단추를 주문서 이동으로 표시하고 전송할 때도 구매 탭 범위를 지킨다")
    void displaysAndChecksGrantedPurchaseButton() {
        var grants = mock(PurchaseTabGrants.class);
        var preparation = mock(PurchasePreparationGrants.class);
        var tabs = mock(BrowserTabControl.class);
        var acts = mock(BrowserPageActs.class);
        var gate = new BrowserPurchaseGrant(grants, preparation, tabs, acts, RESOURCES,
            mock(DelegationOutput.class), mock(PurchaseSubmissions.class), new BrowserToolSites());
        var execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(31L);
        when(execution.conversationId()).thenReturn(40L);
        when(execution.subtaskId()).thenReturn(null);
        var caller = new McpCaller(new CurrentUser(7L, "test@example.com", "테스트", 1L, UserRole.MEMBER),
            execution, new McpCallContext("root", "root", "call"));
        var read = new PageRead(READ.status(), READ.site(), READ.title(), READ.text(), false, List.of(
            Map.of("ref", "e1", "kind", "button", "label", "바로구매", "delegatable", true)), false, "S1");
        var seen = new ScreenRead("T1", read, null, PRODUCT, "1");
        var view = PageActScreen.seen(seen, List.of());
        var steps = List.of(PageStep.click("e1"));
        var log = new PageActLog(new WorkLogContext(7L, null, null, null, 31L), "browser:mcp:call_1");
        when(preparation.allows(7L, 31L, 40L)).thenReturn(true);
        BrowserKey browserKey = caller.browserKey();
        when(tabs.list(browserKey, caller.browserTabScope())).thenReturn(new BrowserTabs(true, List.of(new CdpTarget("T1", "상품", PRODUCT))));
        assertThat(gate.available(caller, seen)).isFalse();
        assertThat(gate.delegated(caller, view, steps, log).refused()).isTrue();

        var scope = caller.browserTabScope();
        when(grants.find(7L, scope, "T1")).thenReturn(Optional.of(GRANT));
        when(tabs.list(browserKey, scope)).thenReturn(new BrowserTabs(true, List.of(new CdpTarget("T1", "상품", PRODUCT))));
        when(acts.shop(eq(browserKey), eq(view), anyString(), eq(steps), eq(log), eq(scope))).thenReturn(new PageActResult(PageActStatus.DONE, 1));
        assertThat(gate.available(caller, seen)).isTrue();
        assertThat(read.modelElements(true, null, Set.of()).getFirst()).doesNotContainKeys("human_only", "delegatable");
        assertThat(gate.available(caller, new ScreenRead("T1", read, null, PRODUCT + "4", "1"))).isFalse();
        assertThat(gate.delegated(caller, view, steps, log).refused()).isFalse();
        verify(acts).shop(eq(browserKey), eq(view), anyString(), eq(steps), eq(log), eq(scope));
    }


    @Test
    @DisplayName("새 주문서 준비는 결제 단추와 주문서의 범용 변경을 막고 같은 문서의 옵션만 받는다")
    void preparationNeverGrantsPayment() {
        var preparing = new Grant(PRODUCT, List.of("검정"), 2, GRANT.checkoutPages(), GRANT.avoidLabels(), true, true, READ.document());
        assertThat(status(judge.judge(preparing, PRODUCT, READ, List.of(PageStep.click("e4")))))
            .isEqualTo("purchase_human_only");
        assertThat(status(judge.judge(preparing, "https://orders.example.test/sheet/1", READ,
            List.of(PageStep.select("e2", "검정"))))).isEqualTo("purchase_checkout_page");
        var changed = new PageRead(READ.status(), READ.site(), READ.title(), READ.text(), false, READ.elements(), false, "OTHER");
        assertThat(status(judge.judge(preparing, PRODUCT, changed, List.of(PageStep.select("e2", "검정")))))
            .isEqualTo("purchase_page_changed");
        var allowed = judge.judge(preparing, PRODUCT, READ, List.of(PageStep.select("e2", "검정")));
        assertThat(status(allowed)).isNull();
        assertThat(allowed.allowHuman()).isFalse();
    }


    @Test
    @DisplayName("모델이 읽은 뒤 탭이나 같은 번호의 폼이 바뀌면 클릭할 수 없다")
    void requiresSamePageAndEffect() {
        var caller = new McpCaller(new CurrentUser(7L, "test@example.com", "테스트", 1L, UserRole.MEMBER),
            mock(AgentExecution.class), new McpCallContext("root", "root", "call"));
        assertThat(judge.stale(caller, VIEW.seen(), List.of("e1"))).isTrue();
        judge.remember(caller, VIEW.seen());
        assertThat(judge.stale(caller, VIEW.seen(), List.of("e1"))).isFalse();
        assertThat(judge.stale(caller, new ScreenRead("T2", READ, null), List.of("e1"))).isTrue();
        var changed = new PageRead(PageReadStatus.OK, READ.site(), "", "", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "팝업 닫기", "effect", "blocked")), false, "S1");
        assertThat(judge.stale(caller, new ScreenRead("T1", changed, null), List.of("e1"))).isTrue();
    }


    @Test
    @DisplayName("비서가 칸을 채워 값과 그 표시만 달라지면 다시 읽지 않고 같은 칸을 또 채울 수 있고, 칸의 이름이나 종류가 바뀌면 거절한다")
    void refillsSameFieldAfterItsValueChanged() {
        var caller = clickCaller(mock(AgentExecution.class));
        judge.remember(caller, clickScreen(field("소개", "text", Map.of("value_empty", true))));

        for (Map<String, Object> value : List.<Map<String, Object>>of(Map.of("value", "첫 글"),
            Map.of("value", "[가림] 긴 글", "value_redacted", true, "value_truncated", true), Map.of("value_withheld", true, "value_present", true), Map.of())) {
            assertThat(judge.stale(caller, clickScreen(field("소개", "text", value)), List.of("e1"))).as("%s", value).isFalse();
        }
        assertThat(judge.stale(caller, clickScreen(field("받는 사람", "text", Map.of("value_empty", true))), List.of("e1"))).isTrue();
        assertThat(judge.stale(caller, clickScreen(field("소개", "password", Map.of("value_empty", true))), List.of("e1"))).isTrue();
    }


    @Test
    @DisplayName("구매 화면에서 수량 칸을 채운 뒤에도 누를 단추의 이름이나 동작이 바뀌면 거절한다")
    void refusesChangedPurchaseButtonAfterFill() {
        var caller = clickCaller(mock(AgentExecution.class));
        Map<String, Object> buy = Map.of("ref", "e2", "kind", "button", "label", "구매하기", "effect", "purchase");
        judge.remember(caller, clickScreen(field("수량", "text", Map.of("value", "1")), buy));
        var filled = field("수량", "text", Map.of("value", "2"));

        assertThat(judge.stale(caller, clickScreen(filled, buy), List.of("e1", "e2"))).isFalse();
        assertThat(judge.stale(caller, clickScreen(filled, Map.of("ref", "e2", "kind", "button", "label", "바로 결제", "effect", "purchase")),
            List.of("e1", "e2"))).isTrue();
        assertThat(judge.stale(caller, clickScreen(filled, Map.of("ref", "e2", "kind", "button", "label", "구매하기", "effect", "blocked")),
            List.of("e1", "e2"))).isTrue();
    }


    @Test
    @DisplayName("이름과 주변 글이 같은 단추가 여럿이어도 화면이 그대로면 원래 번호로 누른다")
    void preservesExactClickWithRepeatedButtons() {
        var caller = new McpCaller(new CurrentUser(7L, "test@example.com", "테스트", 1L, UserRole.MEMBER),
            mock(AgentExecution.class), new McpCallContext("root", "root", "call"));
        var screen = clickScreen(button("e1", "상품 선택"), button("e2", "상품 선택"));
        judge.remember(caller, screen);

        assertThat(judge.clickRef(caller, screen, "e2")).contains(new ObservedClick("e2", false));
        assertThat(screen.read().clickTarget(screen.read().target("e2").orElseThrow()).clickMatch()).isNull();
    }


    @Test
    @DisplayName("앞 요소가 바뀌어 번호가 밀려도 역할과 주변 글이 같은 단추를 찾는다")
    void findsRenumberedClick() {
        var caller = new McpCaller(new CurrentUser(7L, "test@example.com", "테스트", 1L, UserRole.MEMBER),
            mock(AgentExecution.class), new McpCallContext("root", "root", "call"));
        judge.remember(caller, clickScreen(button("e1", "상품 선택"), button("e2", "배송 안내")));
        var current = clickScreen(button("e2", "배송 안내"), button("e3", "상품 선택"));

        assertThat(judge.clickRef(caller, current, "e1")).contains(new ObservedClick("e3", true));
        assertThat(judge.stale(caller, current, List.of("e1"))).isTrue();
    }


    @Test
    @DisplayName("단추의 번호와 이름이 그대로면 바로 옆 수량 글이 바뀌어도 원래 번호로 누른다")
    void preservesExactClickWhenNearbyTextChanges() {
        var caller = clickCaller(mock(AgentExecution.class));
        judge.remember(caller, clickScreen(button("e1", "수량 1")));

        assertThat(judge.clickRef(caller, clickScreen(button("e1", "수량 2")), "e1")).contains(new ObservedClick("e1", false));
    }


    @Test
    @DisplayName("누를 단추가 사라지거나 같은 이름의 단추가 늘어나면 거절한다")
    void refusesMissingOrAdditionalClick() {
        var caller = new McpCaller(new CurrentUser(7L, "test@example.com", "테스트", 1L, UserRole.MEMBER),
            mock(AgentExecution.class), new McpCallContext("root", "root", "call"));
        judge.remember(caller, clickScreen(button("e1", "상품 선택")));

        assertThat(judge.clickRef(caller, clickScreen(button("e2", "배송 안내")), "e1")).isEmpty();
        assertThat(judge.clickRef(caller, clickScreen(button("e1", "상품 선택"), button("e2", "배송 안내")), "e1")).isEmpty();
    }


    @Test
    @DisplayName("클릭할 권한이 있는 구매 탭에서도 다시 찾은 클릭만 거절한다")
    void refusesReboundClickWithPurchaseGrant() {
        var grants = mock(PurchaseTabGrants.class);
        var tabs = mock(BrowserTabControl.class);
        var acts = mock(BrowserPageActs.class);
        var preparation = mock(PurchasePreparationGrants.class);
        var gate = new BrowserPurchaseGrant(grants, preparation, tabs, acts, RESOURCES,
            mock(DelegationOutput.class), mock(PurchaseSubmissions.class), new BrowserToolSites());
        var caller = clickCaller(mock(AgentExecution.class));
        var scope = caller.browserTabScope();
        var steps = List.of(PageStep.click("e1"));
        var log = mock(PageActLog.class);
        when(preparation.allows(7L, caller.executionId(), caller.originExecution().conversationId())).thenReturn(true);
        when(grants.find(7L, scope, "T1")).thenReturn(Optional.of(GRANT));
        BrowserKey browserKey = caller.browserKey();
        when(tabs.list(browserKey, scope)).thenReturn(new BrowserTabs(true, List.of(new CdpTarget("T1", "상품", PRODUCT))));

        var result = gate.act(caller, VIEW, steps, false, log, true).orElseThrow();
        assertThat(result.refused()).isTrue();
        assertThat(result.body()).containsEntry("status", "purchase_page_changed");
        verifyNoInteractions(acts);

        String screen = READ.screen(List.of("e1"));
        when(acts.act(browserKey, VIEW, screen, steps, false, false, PRODUCT, log, scope)).thenReturn(new PageActResult(PageActStatus.DONE, 1));
        assertThat(gate.act(caller, VIEW, steps, false, log, false).orElseThrow().body()).containsEntry("status", "done");
        verify(acts).act(browserKey, VIEW, screen, steps, false, false, PRODUCT, log, scope);
    }


    @Test
    @DisplayName("맡긴 구매 탭의 준비 단계는 읽기 방식이 달라져도 번호가 그대로인 단추를 누르고, 번호가 밀리면 다시 읽은 새 번호로만 누른다")
    void findsSameControlInBoundPurchaseTab() {
        var execution = mock(AgentExecution.class);
        var caller = clickCaller(execution);
        var acts = mock(BrowserPageActs.class);
        var rules = new BrowserToolSites();
        when(execution.id()).thenReturn(31L);
        var gate = boundGate(execution, acts, mock(PurchaseSubmissions.class), rules);
        gate.remember(caller, clickScreen(booking("e1", "인원/좌석 선택", "blocked"), booking("e2", "결제하기", "blocked")));
        assertThat(gate.choiceTab(caller)).isTrue();

        // 맡기지 않은 읽기는 위임 가능 표시와 효과가 다르다
        Map<String, Object> plain = new LinkedHashMap<>(booking("e1", "인원/좌석 선택", "locked"));
        plain.remove("delegatable");
        assertThat(gate.clickRef(caller, clickScreen(plain), "e1")).contains(new ObservedClick("e1", false));
        var moved = clickScreen(booking("e1", "광고", "blocked"), booking("e4", "인원/좌석 선택", "blocked"));
        assertThat(gate.clickRef(caller, moved, "e1")).isEmpty();
        assertThat(rules.rule(31L, "call")).contains("click_observation:ref");

        when(acts.assigned(any(), any(), any(), any(), any(), any(), any())).thenReturn(new PageActResult(PageActStatus.DONE, 1, "T1"));
        var view = PageActScreen.seen(moved, List.of());
        assertThat(gate.delegated(caller, view, List.of(PageStep.click("e1")), mock(PageActLog.class)).body())
            .containsEntry("status", "purchase_page_changed").hasEntrySatisfying("message", text -> assertThat(text.toString()).contains("다시 읽고 새 ref 로"));
        verifyNoInteractions(acts);
        gate.remember(caller, moved);
        assertThat(gate.delegated(caller, view, List.of(PageStep.click("e4")), mock(PageActLog.class)).refused()).isFalse();
        BrowserKey browserKey = caller.browserKey();
        verify(acts).assigned(eq(browserKey), eq(view), any(), eq(List.of(PageStep.click("e4"))), any(), any(), any());

        gate.remember(caller, clickScreen(booking("e1", "인원/좌석 선택", "blocked")));
        assertThat(gate.clickRef(caller, clickScreen(booking("e1", "결제하기", "blocked")), "e1")).as("다른 결제 단추로 바뀜").isEmpty();
        assertThat(rules.rule(31L, "call")).contains("click_observation:kind,label");
        assertThat(gate.clickRef(caller, clickScreen(booking("e3", "인원/좌석 선택", "blocked"), booking("e4", "인원/좌석 선택", "blocked")), "e1"))
            .as("같은 이름의 단추가 둘").isEmpty();
        assertThat(rules.rule(31L, "call")).contains("click_observation:name_count");
    }


    @Test
    @DisplayName("맡긴 구매 탭에서도 같은 이름의 단추가 늘면 번호가 같아도 누르지 않고, 켜짐 상태나 링크 목적지가 바뀐 같은 이름도 누르지 않는다")
    void refusesAmbiguousControlInBoundPurchaseTab() {
        var execution = mock(AgentExecution.class);
        var caller = clickCaller(execution);
        var rules = new BrowserToolSites();
        when(execution.id()).thenReturn(31L);
        var gate = boundGate(execution, mock(BrowserPageActs.class), mock(PurchaseSubmissions.class), rules);
        Map<String, Object> next = Map.of("ref", "e1", "kind", "button", "label", "다음");
        Map<String, Object> agree = Map.of("ref", "e2", "kind", "input", "label", "동의", "toggle", true, "checked", false);
        Map<String, Object> detail = Map.of("ref", "e3", "kind", "link", "label", "상영관 안내", "href", "https://tickets.example.test/one");
        gate.remember(caller, clickScreen(next, agree, detail));

        assertThat(gate.clickRef(caller, clickScreen(next, Map.of("ref", "e2", "kind", "button", "label", "다음")), "e1")).isEmpty();
        assertThat(gate.clickRef(caller, clickScreen(Map.of("ref", "e1", "kind", "input", "label", "동의", "toggle", true, "checked", true)), "e2")).isEmpty();
        assertThat(rules.rule(31L, "call")).contains("click_observation:checked");
        assertThat(gate.clickRef(caller, clickScreen(
            Map.of("ref", "e1", "kind", "link", "label", "상영관 안내", "href", "https://tickets.example.test/two")), "e3")).isEmpty();
        assertThat(rules.rule(31L, "call")).contains("click_observation:href");
    }


    @Test
    @DisplayName("구매를 맡겨도 결제 제출은 번호가 밀린 단추를 다시 찾지 않고 보내지 않는다")
    void submitStaysStrict() {
        var execution = mock(AgentExecution.class);
        var caller = clickCaller(execution);
        var acts = mock(BrowserPageActs.class);
        var submissions = mock(PurchaseSubmissions.class);
        var order = new PurchaseSubmissions.Order(UUID.randomUUID(), 1L, "영화", "극장", List.of(), List.of(), 1, 0, "카드", "", 16000, 16000, false);
        var gate = boundGate(execution, acts, submissions, new BrowserToolSites(), order.offerId());
        gate.remember(caller, clickScreen(booking("e1", "결제하기", "blocked")));

        var view = PageActScreen.seen(clickScreen(booking("e2", "결제하기", "blocked")), List.of());
        for (String ref : List.of("e1", "e2")) {
            assertThat(gate.submit(caller, view, List.of(PageStep.click(ref)), mock(PageActLog.class), order, next -> null).body())
                .containsEntry("status", "purchase_page_changed")
                .containsEntry("message", RESOURCES.text(BrowserToolText.PAGE_CHANGED_MESSAGE));
        }
        verifyNoInteractions(acts);
        verify(submissions, never()).claim(any(), any(), any());
        verify(submissions, times(2)).awaitingResult(execution);
        verifyNoMoreInteractions(submissions);
    }


    @Test
    @DisplayName("결제를 보내고 결과를 기다리는 동안 다시 제출하면 화면이 그대로든 바뀌었든 새 번호를 권하지 않고 주문 내역부터 확인하게 한다")
    void resubmitWhileCheckingNeverSuggestsPressingAgain() {
        var execution = mock(AgentExecution.class);
        var caller = clickCaller(execution);
        var acts = mock(BrowserPageActs.class);
        var submissions = mock(PurchaseSubmissions.class);
        when(submissions.awaitingResult(execution)).thenReturn(true);
        var order = new PurchaseSubmissions.Order(UUID.randomUUID(), 1L, "영화", "극장", List.of(), List.of(), 1, 0, "카드", "", 16000, 16000, false);
        var gate = boundGate(execution, acts, submissions, new BrowserToolSites(), order.offerId());
        var seen = clickScreen(booking("e1", "결제하기", "blocked"));
        gate.remember(caller, seen);

        for (var now : List.of(seen, clickScreen(booking("e2", "결제하기", "blocked")))) {
            var again = gate.submit(caller, PageActScreen.seen(now, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order, next -> null);
            assertThat(again.refused()).isTrue();
            assertThat(again.body()).containsEntry("status", "checking_orders");
            assertThat(again.body().get("message").toString()).contains("주문 내역을 확인하기 전에는 다시 누르지 않는다").doesNotContain("새 ref 로 조작한다");
        }
        verifyNoInteractions(acts);
        verify(submissions, never()).claim(any(), any(), any());
    }


    @Test
    @DisplayName("결제를 보내고 결과를 기다리는 동안 앱에 넣을 코드가 보이면 인증 화면 표시가 없어도 결제 인증으로 보아 비서가 확인을 누르지 않는다")
    void codeScreenWhileAwaitingResultIsPaymentAuthentication() {
        var execution = mock(AgentExecution.class);
        var caller = clickCaller(execution);
        var submissions = mock(PurchaseSubmissions.class);
        var gate = boundGate(execution, mock(BrowserPageActs.class), submissions, new BrowserToolSites(), UUID.randomUUID());
        var code = clickScreen(Map.of("ref", "e1", "kind", "input", "label", "", "readonly", true, "shown_code", "1234567"));

        assertThat(gate.paymentAuthentication(caller, code)).isFalse();
        when(submissions.awaitingResult(execution)).thenReturn(true);
        assertThat(gate.paymentAuthentication(caller, code)).isTrue();
    }


    @Test
    @DisplayName("맡긴 주문서에 본인 확인을 마친 인증번호 칸이 남아 있어도 결제 인증으로 보지 않는다")
    void finishedVerificationOnOrderSheetIsNotPaymentAuthentication() {
        var caller = clickCaller(mock(AgentExecution.class));
        var preparation = mock(PurchasePreparationGrants.class);
        when(preparation.allows(anyLong(), any(), any())).thenReturn(true);
        var grants = mock(PurchaseTabGrants.class);
        when(grants.find(any(), any(), eq("T1"))).thenReturn(Optional.of(GRANT));
        var gate = new BrowserPurchaseGrant(grants, preparation, mock(BrowserTabControl.class), null, RESOURCES, mock(DelegationOutput.class),
            mock(PurchaseSubmissions.class), new BrowserToolSites());

        for (var done : List.of("disabled", "readonly")) {
            var sheet = codeScreen(Map.of("ref", "e1", "kind", "input", "label", "인증번호", done, true, PageRead.SHOWN_CODE, "787878"));
            assertThat(gate.available(caller, sheet)).isTrue();
            assertThat(gate.paymentAuthentication(caller, sheet)).as(done).isFalse();
        }
    }


    private static ScreenRead codeScreen(Map<String, Object> code) {
        return new ScreenRead("T1", clickScreen(code).read(), null, PRODUCT, "1");
    }


    @Test
    @DisplayName("구매를 맡기기 전에도 제자리 링크의 번호가 밀리면 누르지 않고, 다시 읽은 새 번호로는 누른다")
    void rereadsMovedLinkBeforePurchase() {
        var caller = clickCaller(mock(AgentExecution.class));
        judge.remember(caller, clickScreen(booking("e1", "인원/좌석 선택", "blocked")));

        var moved = clickScreen(booking("e3", "인원/좌석 선택", "blocked"));
        assertThat(judge.clickRef(caller, moved, "e1")).isEmpty();
        assertThat(judge.clickRef(caller, clickScreen(booking("e1", "결제하기", "blocked")), "e1")).isEmpty();
        judge.remember(caller, moved);
        assertThat(judge.clickRef(caller, moved, "e3")).contains(new ObservedClick("e3", false));
    }


    @Test
    @DisplayName("상품마다 주소가 같은 장바구니 링크와 base 아래의 # 링크도 번호가 밀리거나 같은 이름이 늘면 누르지 않고 다시 읽게 한다")
    void refusesMovedLinkWithSameAddress() {
        var caller = clickCaller(mock(AgentExecution.class));
        var bound = boundGate(caller.originExecution(), mock(BrowserPageActs.class), mock(PurchaseSubmissions.class), new BrowserToolSites());
        for (var gate : List.of(judge, bound)) {
            for (String address : List.of("https://shop.example.test/cart", "https://shop.example.test/shop/#", "")) {
                Map<String, Object> first = destination("e1", address);
                Map<String, Object> second = destination("e2", address);
                gate.remember(caller, clickScreen(first));
                assertThat(gate.clickRef(caller, clickScreen(second), "e1")).as("번호가 밀림 %s", address).isEmpty();
                assertThat(gate.clickRef(caller, clickScreen(first, second), "e1")).as("같은 이름이 늘어남 %s", address).isEmpty();
                assertThat(gate.clickRef(caller, clickScreen(first), "e1")).contains(new ObservedClick("e1", false));
                gate.remember(caller, clickScreen(second));
                assertThat(gate.clickRef(caller, clickScreen(second), "e2")).as("다시 읽은 번호").contains(new ObservedClick("e2", false));
            }
        }
    }


    @Test
    @DisplayName("맡긴 구매 탭에서 읽은 상품이 사라지고 다른 상품의 같은 이름 단추 하나만 남으면 목록이 잘렸든 아니든 누르지 않는다")
    void refusesOtherProductWithSameName() {
        var execution = mock(AgentExecution.class);
        var caller = clickCaller(execution);
        var rules = new BrowserToolSites();
        when(execution.id()).thenReturn(31L);
        var gate = boundGate(execution, mock(BrowserPageActs.class), mock(PurchaseSubmissions.class), rules);
        for (boolean truncated : List.of(false, true)) {
            gate.remember(caller, clickScreen(truncated, place("e149", "button", "선택", "blocked")));
            assertThat(gate.clickRef(caller, clickScreen(truncated, place("e148", "button", "선택", "blocked")), "e149")).isEmpty();
            assertThat(rules.rule(31L, "call")).contains("click_observation:ref");
        }
        // 앞 버전 이미지는 다른 상품에도 똑같을 수 있는 둘레 글을 보낸다
        Map<String, Object> old = new LinkedHashMap<>(place("e1", "button", "선택", "blocked"));
        old.put("around", "특가 무료배송");
        gate.remember(caller, clickScreen(old));
        Map<String, Object> other = new LinkedHashMap<>(old);
        other.put("ref", "e3");
        assertThat(gate.clickRef(caller, clickScreen(other), "e1")).isEmpty();
        // 앞 상품이 사라져 뒤 상품이 같은 번호로 당겨졌다
        gate.remember(caller, clickScreen(place("e1", "button", "선택", "blocked"), place("e2", "button", "선택", "blocked")));
        assertThat(gate.clickRef(caller, clickScreen(place("e1", "button", "선택", "blocked")), "e1")).isEmpty();
    }


    @Test
    @DisplayName("목적지가 있던 링크의 목적지가 없어지거나 새로 생기면 번호와 이름이 같아도 누르지 않는다")
    void refusesChangedDestinationAtSameRef() {
        var caller = clickCaller(mock(AgentExecution.class));
        Map<String, Object> with = destination("e1", "https://shop.example.test/one");
        Map<String, Object> without = new LinkedHashMap<>(with);
        without.remove(PageRead.DESTINATION);
        // 효과가 달라 읽은 때 그대로가 아닌 화면이다
        without.put("effect", "locked");
        judge.remember(caller, clickScreen(with));
        assertThat(judge.clickRef(caller, clickScreen(without), "e1")).isEmpty();
        judge.remember(caller, clickScreen(without));
        assertThat(judge.clickRef(caller, clickScreen(with), "e1")).isEmpty();
    }


    private static Map<String, Object> destination(String ref, String address) {
        var row = new LinkedHashMap<String, Object>(Map.of("ref", ref, "kind", "link", "label", "선택", "effect", "blocked"));
        if (!address.isEmpty()) {
            row.put(PageRead.DESTINATION, address);
        }
        return row;
    }


    private static BrowserPurchaseGrant boundGate(AgentExecution execution, BrowserPageActs acts, PurchaseSubmissions submissions, BrowserToolSites rules) {
        return boundGate(execution, acts, submissions, rules, UUID.randomUUID());
    }


    private static BrowserPurchaseGrant boundGate(AgentExecution execution, BrowserPageActs acts, PurchaseSubmissions submissions, BrowserToolSites rules,
        UUID offer) {
        var tabs = mock(BrowserTabControl.class);
        var preparation = mock(PurchasePreparationGrants.class);
        when(preparation.usesChoice(execution)).thenReturn(true);
        when(preparation.allows(anyLong(), any(), any())).thenReturn(true);
        when(tabs.screenSince(any())).thenReturn(Optional.of(Instant.EPOCH));
        when(preparation.bind(eq(execution), eq("T1"), eq(Instant.EPOCH), eq("S1"), anyBoolean()))
            .thenReturn(Optional.of(new Bound(offer, 1L, "T1", Instant.EPOCH, "S1")));
        return new BrowserPurchaseGrant(null, preparation, tabs, acts, RESOURCES, mock(DelegationOutput.class), submissions, rules);
    }


    private static Map<String, Object> booking(String ref, String label, String effect) {
        return place(ref, "link", label, effect);
    }


    private static Map<String, Object> place(String ref, String kind, String label, String effect) {
        return Map.of("ref", ref, "kind", kind, "label", label, "effect", effect, "delegatable", true);
    }


    @Test
    @DisplayName("결제 화면에서는 같은 단추라도 번호가 밀리면 다시 찾지 않는다")
    void doesNotRebindOnPaymentScreen() {
        var caller = clickCaller(mock(AgentExecution.class));
        judge.remember(caller, clickScreen(button("e1", "상품 선택")));
        var payment = new PageRead(READ.status(), READ.site(), "", "", false, List.of(button("e2", "상품 선택")),
            false, READ.document(), "", true);

        assertThat(judge.clickRef(caller, new ScreenRead("T1", payment, null), "e1")).isEmpty();
    }


    private static McpCaller clickCaller(AgentExecution execution) {
        return new McpCaller(new CurrentUser(7L, "test@example.com", "테스트", 1L, UserRole.MEMBER),
            execution, new McpCallContext("root", "root", "call"));
    }


    @SafeVarargs
    private static ScreenRead clickScreen(Map<String, Object>... buttons) {
        return clickScreen(false, buttons);
    }


    @SafeVarargs
    private static ScreenRead clickScreen(boolean truncated, Map<String, Object>... buttons) {
        return new ScreenRead("T1", new PageRead(PageReadStatus.OK, READ.site(), "", "", false,
            List.of(buttons), truncated, "S1"), null);
    }


    private static Map<String, Object> field(String label, String type, Map<String, Object> value) {
        var row = new LinkedHashMap<String, Object>(Map.of("ref", "e1", "kind", "input", "label", label, "input_type", type));
        row.putAll(value);
        return row;
    }


    private static Map<String, Object> button(String ref, String context) {
        return Map.of("ref", ref, "kind", "button", "label", "펼치기", PageRead.CLICK_KEY, context);
    }


    private static Object status(PurchaseGrantDecision decision) {
        assertThat(decision.granted()).isTrue();
        return decision.refusal() == null ? null : decision.refusal().get("status");
    }


    @Test
    @DisplayName("맡긴 주문서와 승인한 제출이 연 창의 확인 창에만 답하고, 결제를 확정하는 창은 제출 뒤 결과를 기다리는 동안 한 번만 수락한다")
    void answersDialogsOnlyForApprovedPurchase() {
        var submissions = mock(PurchaseSubmissions.class);
        var tabs = mock(BrowserTabControl.class);
        var acts = mock(BrowserPageActs.class);
        var preparation = mock(PurchasePreparationGrants.class);
        var execution = mock(AgentExecution.class);
        var caller = clickCaller(execution);
        var gate = new BrowserPurchaseGrant(null, preparation, tabs, acts, RESOURCES, mock(DelegationOutput.class), submissions, new BrowserToolSites());
        var order = new PurchaseSubmissions.Order(UUID.randomUUID(), 1L, "영화", "극장", List.of(), List.of(), 1, 0, "토스페이", null, 1000, 1000, true);
        var bound = new Bound(order.offerId(), 1L, "T1", Instant.EPOCH, "S1");
        var claim = new PurchaseSubmissions.Claim(1L, UUID.randomUUID());
        when(tabs.ledActs(any())).thenReturn(LedActs.NONE);
        when(preparation.usesChoice(execution)).thenReturn(true);
        when(preparation.allows(7L, caller.executionId(), caller.originExecution().conversationId())).thenReturn(true);
        when(tabs.screenSince(caller.browserKey())).thenReturn(Optional.of(Instant.EPOCH));
        when(preparation.bind(eq(execution), eq("T1"), eq(Instant.EPOCH), eq("S1"), anyBoolean())).thenReturn(Optional.of(bound));
        assertThat(gate.answersDialog(caller, "T1")).as("승인하기 전").isFalse();
        when(preparation.assigned(execution, "T1", Instant.EPOCH)).thenReturn(true);
        assertThat(gate.answersDialog(caller, "T1")).isTrue();
        assertThat(gate.answersDialog(caller, "OTHER")).isFalse();
        assertThat(gate.claimConfirmation(caller)).as("제출 전").isFalse();

        when(tabs.tabIds(caller.browserKey())).thenReturn(Optional.of(Set.of("T1", "AD")));
        when(tabs.openedBy(caller.browserKey(), "T1")).thenReturn(Optional.of(Set.of("AD")));
        when(submissions.claim(execution, bound, order)).thenReturn(Optional.of(claim));
        var seen = new ScreenRead("T1", new PageRead(PageReadStatus.OK, "shop.example.com", "주문서", "", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "결제하기", "delegatable", true)), false, "S1", "", true, false), null, "https://shop.example.com/order", "1");
        gate.remember(caller, seen);
        when(acts.assigned(any(), any(), any(), any(), any(), any(), any())).thenReturn(new PageActResult(PageActStatus.STOPPED, 0, "T1", null)
            .with(new PageDialogs(new PageDialog("confirm", "결제하시겠습니까?"), List.of())));
        var outcome = gate.submit(caller, PageActScreen.seen(seen, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order, next -> null);
        assertThat(outcome.body().toString()).contains("결제하시겠습니까?", "browser_dialog_answer");
        when(preparation.assigned(execution, "T1", Instant.EPOCH)).thenReturn(false);
        when(submissions.awaitingResult(execution)).thenReturn(true);
        when(tabs.list(any(), any())).thenReturn(new BrowserTabs(true, List.of(new CdpTarget("T1", "", "https://shop.example.com/order"), new CdpTarget("AD", "", "https://ad.example.net/"),
            new CdpTarget("PAY", "", "https://pay.example.org/"))));

        assertThat(gate.answersDialog(caller, "T1")).as("누르는 도중 창이 막은 결제 화면").isTrue();
        assertThat(gate.answersDialog(caller, null)).as("어느 탭의 창인지 모른다").isFalse();
        when(tabs.directlyOpenedBy(eq(caller.browserKey()), any(), eq("T1"))).thenReturn(true);
        when(tabs.openedBy(caller.browserKey(), "T1")).thenReturn(Optional.of(Set.of("AD", "PAY")));
        assertThat(gate.answersDialog(caller, "AD")).as("주문서가 제출 전에 연 광고 창").isFalse();
        assertThat(gate.answersDialog(caller, "PAY")).as("승인한 제출이 새로 연 창").isTrue();
        when(tabs.list(any(), any())).thenReturn(new BrowserTabs(true, List.of(new CdpTarget("PAY", "", "https://shop.example.com/order"))));
        assertThat(gate.answersDialog(caller, "PAY")).as("새 창에 다시 열린 주문서").isFalse();
        when(tabs.list(any(), any())).thenReturn(new BrowserTabs(true, List.of(new CdpTarget("PAY", "", "https://pay.example.org/"))));
        when(tabs.openedBy(caller.browserKey(), "T1")).thenReturn(Optional.of(Set.of("AD", "PAY", "AD2")));
        assertThat(gate.answersDialog(caller, "PAY")).as("새 창이 둘이라 어느 것이 결제 창인지 모른다").isFalse();
        assertThat(gate.claimConfirmation(caller)).isTrue();
        assertThat(gate.claimConfirmation(caller)).as("두 번째 확정").isFalse();
    }


    @Test
    @DisplayName("페이지 안의 결제 확인은 승인한 제출 뒤 새로 뜬 것만 누르고, 제출한 단추일 수 있으면 누르지 않으며, 눌리지 않은 것이 확실하면 다시 누를 수 있고, 브라우저 확인 창의 수락과 합쳐 한 번만 한다")
    void confirmsOnPageOnceAfterSubmission() {
        var submissions = mock(PurchaseSubmissions.class);
        var tabs = mock(BrowserTabControl.class);
        var acts = mock(BrowserPageActs.class);
        var preparation = mock(PurchasePreparationGrants.class);
        var execution = mock(AgentExecution.class);
        var caller = clickCaller(execution);
        var gate = new BrowserPurchaseGrant(null, preparation, tabs, acts, RESOURCES, mock(DelegationOutput.class), submissions, new BrowserToolSites());
        var order = new PurchaseSubmissions.Order(UUID.randomUUID(), 1L, "컵", "가게", List.of(), List.of(), 1, 0, "토스페이", null, 1000, 1000, true);
        var bound = new Bound(order.offerId(), 1L, "T1", Instant.EPOCH, "S1");
        when(tabs.ledActs(any())).thenReturn(LedActs.NONE);
        when(preparation.usesChoice(execution)).thenReturn(true);
        when(preparation.allows(7L, caller.executionId(), caller.originExecution().conversationId())).thenReturn(true);
        when(tabs.screenSince(caller.browserKey())).thenReturn(Optional.of(Instant.EPOCH));
        when(preparation.bind(eq(execution), eq("T1"), eq(Instant.EPOCH), eq("S1"), anyBoolean())).thenReturn(Optional.of(bound));
        when(submissions.claim(execution, bound, order)).thenReturn(Optional.of(new PurchaseSubmissions.Claim(1L, UUID.randomUUID())));
        // 일반 읽기는 결제 화면의 요소에 맡길 수 있다는 표시를 붙이지 않고, 구매용 읽기만 붙인다
        var plain = confirmScreen("T1", Map.of("ref", "e1", "kind", "button", "label", "확인", "effect", "locked"));
        var assigned = confirmScreen("T1", Map.of("ref", "e1", "kind", "button", "label", "확인", "delegatable", true, "follows_submit", true));
        var click = List.of(PageStep.click("e1"));
        when(tabs.readAssigned(any(), any(), any(), any(), any(), any())).thenReturn(assigned);
        gate.remember(caller, assigned);
        assertThat(gate.confirmationRead(caller, assigned, List.of(), List.of("e1")).read().status()).as("제출 전").isNotEqualTo(PageReadStatus.OK);
        when(acts.assigned(any(), any(), any(), any(), any(), any(), any())).thenReturn(new PageActResult(PageActStatus.DONE, 1, "T1"));
        gate.submit(caller, PageActScreen.seen(assigned, List.of()), click, mock(PageActLog.class), order, next -> null);
        when(preparation.bind(any(), any(), any(), any(), anyBoolean())).thenReturn(Optional.empty());
        when(submissions.awaitingResult(execution)).thenReturn(true);

        assertThat(gate.submit(caller, PageActScreen.seen(assigned, List.of()), click, mock(PageActLog.class), order, next -> null))
            .as("제출 조건을 또 붙이면 누르지 않고 빼는 방법을 알린다").isEqualTo(BrowserPurchaseGrant.checking(RESOURCES, PaymentStep.SHEET, BrowserPurchaseGrant.PAGE_CONFIRM))
            .satisfies(told -> assertThat(told.body().toString()).contains("submission 없이", "누르지 않았다"));
        verify(acts, times(1)).assigned(any(), any(), any(), any(), any(), any(), any());
        gate.remember(caller, plain);
        assertThat(gate.confirmationRead(caller, confirmScreen("OTHER", Map.of("ref", "e1", "kind", "button", "label", "확인")), List.of(), List.of("e1")).read()
            .status()).as("다른 탭").isNotEqualTo(PageReadStatus.OK);
        assertThat(gate.confirmationRead(caller, confirmScreen("T1", Map.of("ref", "e1", "kind", "button", "label", "취소")), List.of(), List.of("e1")).read()
            .status()).as("비서가 읽은 뒤 바뀐 단추").isNotEqualTo(PageReadStatus.OK);
        var screen = gate.confirmationRead(caller, plain, List.of(), List.of("e1"));
        assertThat(screen.read().status()).isEqualTo(PageReadStatus.OK);
        var view = PageActScreen.seen(screen, List.of());
        var sheet = PageActScreen.seen(confirmScreen("T1", Map.of("ref", "e1", "kind", "button", "label", "결제하기", "delegatable", true)), List.of());
        assertThat(gate.confirm(caller, sheet, sheet.seen(), click, mock(PageActLog.class)).body()).as("주문서에 남거나 다시 그린 제출 단추일 수 있다")
            .containsEntry("status", "checking_orders").hasEntrySatisfying("message", told -> assertThat(told.toString()).contains("제출한 단추일 수 있다")
                .doesNotContain("한 번만 누른다"));
        verify(acts, times(1)).assigned(any(), any(), any(), any(), any(), any(), any());
        verify(acts).assigned(any(), any(), any(), any(), any(), any(), eq("submit"));
        when(acts.assigned(any(), any(), any(), any(), any(), any(), any())).thenReturn(new PageActResult(PageActStatus.SCREEN_CHANGED, 0, "T1"))
            .thenReturn(new PageActResult(PageActStatus.NOT_LOGGED, 0, "T1")).thenReturn(PageActResult.covered(0, "T1", null, new Cover("dialog", "광고", List.of())))
            .thenReturn(new PageActResult(PageActStatus.STOPPED, 0, "T1"));
        for (String untouched : List.of("누르기 전에 바뀜", "기록하지 못함", "다른 요소에 가림", "눌렀는지 모름")) {
            assertThat(gate.confirm(caller, view, view.seen(), click, mock(PageActLog.class)).body()).as(untouched).isNotEqualTo(BrowserPurchaseGrant.checking(RESOURCES, PaymentStep.SHEET, "").body());
        }
        assertThat(gate.confirm(caller, view, view.seen(), click, mock(PageActLog.class)).body()).as("한 번을 썼으면 확인을 더 권하지 않는다")
            .isEqualTo(BrowserPurchaseGrant.checking(RESOURCES, PaymentStep.SHEET, "").body());
        assertThat(gate.claimConfirmation(caller)).as("브라우저 확인 창도 더 수락하지 않는다").isFalse();
        verify(acts, times(4)).assigned(any(), any(), any(), any(), any(), any(), eq("follow"));
    }


    @Test
    @DisplayName("한 번 더 묻는 확인은 이미 제출한 그 결제의 것일 때만 주문 내역 확인 없이 누르고, 그 결제인지 확실하지 않으면 누르지 않고 주문 내역부터 확인하게 한다")
    void confirmationSkipsReadinessOnlyForTheSubmittedPayment() {
        var submissions = mock(PurchaseSubmissions.class);
        var tabs = mock(BrowserTabControl.class);
        var acts = mock(BrowserPageActs.class);
        var preparation = mock(PurchasePreparationGrants.class);
        var execution = mock(AgentExecution.class);
        var caller = clickCaller(execution);
        var gate = new BrowserPurchaseGrant(null, preparation, tabs, acts, RESOURCES, mock(DelegationOutput.class), submissions, new BrowserToolSites());
        var order = new PurchaseSubmissions.Order(UUID.randomUUID(), 1L, "컵", "가게", List.of(), List.of(), 1, 0, "토스페이", null, 1000, 1000, true);
        var bound = new Bound(order.offerId(), 1L, "T1", Instant.EPOCH, "S1");
        when(tabs.ledActs(any())).thenReturn(LedActs.NONE);
        when(tabs.screenSince(caller.browserKey())).thenReturn(Optional.of(Instant.EPOCH));
        when(preparation.usesChoice(execution)).thenReturn(true);
        when(preparation.allows(7L, caller.executionId(), caller.originExecution().conversationId())).thenReturn(true);
        when(preparation.bind(eq(execution), eq("T1"), eq(Instant.EPOCH), eq("S1"), anyBoolean())).thenReturn(Optional.of(bound));
        when(submissions.claim(execution, bound, order)).thenReturn(Optional.of(new PurchaseSubmissions.Claim(1L, UUID.randomUUID())));
        when(acts.assigned(any(), any(), any(), any(), any(), any(), any())).thenReturn(new PageActResult(PageActStatus.DONE, 1, "T1"));
        var click = List.of(PageStep.click("e1"));
        var follows = confirmScreen("T1", Map.of("ref", "e1", "kind", "button", "label", "확인", "delegatable", true, "follows_submit", true));
        var unsure = confirmScreen("T1", Map.of("ref", "e1", "kind", "button", "label", "결제하기", "delegatable", true));
        gate.remember(caller, follows);
        gate.submit(caller, PageActScreen.seen(follows, List.of()), click, mock(PageActLog.class), order, next -> null);
        when(preparation.bind(any(), any(), any(), any(), anyBoolean())).thenReturn(Optional.empty());
        when(submissions.awaitingResult(execution)).thenReturn(true);
        when(submissions.checkOrders(execution, null)).thenReturn("주문 내역을 먼저 확인한다");
        doThrow(new PurchaseSubmissions.OrdersUnchecked(null)).when(submissions).requireReady(execution);

        assertThat(gate.confirm(caller, PageActScreen.seen(unsure, List.of()), unsure, click, mock(PageActLog.class)).body()).as("제출한 결제의 확인인지 확실하지 않다")
            .containsEntry("status", "purchase_orders_unchecked").containsEntry("message", "주문 내역을 먼저 확인한다");
        verify(acts, never()).assigned(any(), any(), any(), any(), any(), any(), eq("follow"));

        assertThat(gate.confirm(caller, PageActScreen.seen(follows, List.of()), follows, click, mock(PageActLog.class)).refused()).as("제출한 그 결제의 확인이다").isFalse();
        verify(acts, times(1)).assigned(any(), any(), any(), any(), any(), any(), eq("follow"));
        verify(submissions, times(1)).requireReady(execution);
    }


    private static ScreenRead confirmScreen(String tab, Map<String, Object> button) {
        return new ScreenRead(tab, new PageRead(PageReadStatus.OK, "shop.example.test", "주문서", "", false, List.of(button), false, "S1", "", true, false),
            null, PRODUCT, "1");
    }


    @Test
    @DisplayName("본인 정보를 준비한 구매의 제출이 연 결제 창만 그 정보를 넣을 창이고, 넘긴 뒤나 결과를 기다리지 않을 때는 아니다")
    void onlyWindowOpenedByApprovedSubmissionTakesIdentity() {
        var submissions = mock(PurchaseSubmissions.class);
        var tabs = mock(BrowserTabControl.class);
        var acts = mock(BrowserPageActs.class);
        var preparation = mock(PurchasePreparationGrants.class);
        var execution = mock(AgentExecution.class);
        var caller = clickCaller(execution);
        BrowserKey browserKey = caller.browserKey();
        var gate = new BrowserPurchaseGrant(null, preparation, tabs, acts, RESOURCES, mock(DelegationOutput.class), submissions, new BrowserToolSites());
        var order = new PurchaseSubmissions.Order(UUID.randomUUID(), 1L, "영화", "극장", List.of(), List.of(), 1, 0, "토스페이", null, 1000, 1000, true);
        var bound = new Bound(order.offerId(), 1L, "T1", Instant.EPOCH, "S1");
        var claim = new PurchaseSubmissions.Claim(1L, UUID.randomUUID());
        when(preparation.usesChoice(execution)).thenReturn(true);
        when(preparation.registered(execution)).thenReturn(true);
        when(preparation.allows(7L, caller.executionId(), caller.originExecution().conversationId())).thenReturn(true);
        when(tabs.ledMoves(any())).thenReturn(Optional.of(0L));
        when(tabs.ledActs(any())).thenReturn(LedActs.NONE);
        when(tabs.screenSince(browserKey)).thenReturn(Optional.of(Instant.EPOCH));
        when(preparation.bind(eq(execution), eq("T1"), eq(Instant.EPOCH), eq("S1"), anyBoolean())).thenReturn(Optional.of(bound));
        when(submissions.claim(execution, bound, order)).thenReturn(Optional.of(claim));
        when(submissions.handAppApproval(execution, "PAY")).thenReturn(true);
        when(tabs.tabIds(caller.browserKey())).thenReturn(Optional.of(Set.of("T1")));
        when(tabs.openedBy(caller.browserKey(), "T1")).thenReturn(Optional.of(Set.of("PAY")));
        var seen = new ScreenRead("T1", new PageRead(PageReadStatus.OK, "shop.example.com", "주문서", "", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "결제하기", "delegatable", true)), false, "S1", "", true, false), null, PRODUCT, "1");
        var auth = new ScreenRead("PAY", new PageRead(PageReadStatus.OK, "pay.example.org", "앱에서 승인", "", false, List.of(), false, "S2", "", false, true),
            null, "https://pay.example.org/", "2");
        gate.remember(caller, seen);
        assertThat(gate.assignedOrder(caller)).contains(new PaymentWindow("shop.example.com", "T1"));
        gate.identityReady(caller, "example.test");
        assertThat(gate.paymentDocument(caller, seen)).as("제출 전").isEmpty();
        assertThat(gate.claimPaymentWindow(caller)).as("제출 전").isEmpty();
        when(acts.assigned(eq(browserKey), any(), any(), any(), any(), any(), any())).thenReturn(new PageActResult(PageActStatus.DONE, 1, "T1", "PAY"));

        // 제출을 보낸 뒤에야 결과를 기다린다
        doAnswer(sent -> when(submissions.awaitingResult(execution)).thenReturn(true)).when(submissions).sent(execution, claim, null);

        var outcome = gate.submit(caller, PageActScreen.seen(seen, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order, next -> auth);

        assertThat(outcome.body()).containsEntry("status", "checking_orders");
        assertThat(outcome.body().get("message").toString()).contains("browser_payment_identity", "다시 누르지 않는다");
        verify(submissions).sent(execution, claim, null);
        assertThat(gate.paymentStep(caller, auth)).as("제출이 연 창을 아직 마치지 않았다").isEqualTo(PaymentStep.IDENTITY);
        assertThat(gate.paymentDocument(caller, auth)).contains("example.test");
        assertThat(gate.paymentDocument(caller, seen)).as("주문서").isEmpty();
        for (var again : List.of(gate.checkingOrders(caller, auth).orElseThrow(),
            gate.submit(caller, PageActScreen.seen(auth, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order, next -> auth))) {
            assertThat(again.body()).as("결제 창을 마치기 전에는 주문 내역으로 보내지 않는다").containsEntry("status", "checking_orders")
                .containsEntry("payment_window", true).containsEntry("message", RESOURCES.text(BrowserToolText.PURCHASE_WINDOW_MESSAGE));
        }
        var paying = new ScreenRead("PAY", new PageRead(PageReadStatus.OK, "pay.example.org", "결제", "", false, List.of(), false, "S2", "", true, false), null, "https://pay.example.org/pay", "2");
        assertThat(gate.checkingOrders(caller, paying).orElseThrow().body().get("message").toString()).as("확인을 받지 않는 인증 화면과 달리 결제 화면에서는 확인을 누르는 방법도 알린다")
            .startsWith(RESOURCES.text(BrowserToolText.PURCHASE_WINDOW_MESSAGE)).contains("submission 없이");
        verify(acts, times(1)).assigned(eq(browserKey), any(), any(), any(), any(), any(), any());
        assertThat(gate.submittedTab(caller, "PAY")).isTrue();
        assertThat(gate.submittedTab(caller, "OTHER")).isFalse();
        assertThat(gate.submittedTab(caller, "T1")).as("새 탭이 광고이고 결제는 주문서에서 이어질 수 있어 넘기기는 받는다").isTrue();
        assertThat(gate.besidePaymentTab(caller, "T1")).isTrue();
        assertThat(gate.besidePaymentTab(caller, "PAY")).isFalse();
        when(tabs.openedBy(caller.browserKey(), "T1")).thenReturn(Optional.of(Set.of("PAY", "AD")));
        assertThat(gate.paymentDocument(caller, auth)).as("새 탭이 하나 더 늦게 열렸다").isEmpty();
        when(tabs.openedBy(caller.browserKey(), "T1")).thenReturn(Optional.of(Set.of("PAY")));
        assertThat(gate.claimPaymentWindow(caller)).contains("example.test");
        assertThat(gate.claimPaymentWindow(caller)).as("다른 호출이 보내는 중").isEmpty();
        gate.releasePaymentWindow(caller);
        assertThat(gate.claimPaymentWindow(caller)).as("아무 값도 보내지 않아 돌려줬다").contains("example.test");
        when(submissions.awaitingResult(execution)).thenReturn(false);
        assertThat(gate.paymentDocument(caller, auth)).isEmpty();
        assertThat(gate.submittedTab(caller, "PAY")).isFalse();
        when(submissions.awaitingResult(execution)).thenReturn(true);
        assertThat(gate.handPaymentWindow(caller, "PAY", true)).isTrue();
        assertThat(gate.paymentStep(caller, auth)).as("넘긴 뒤").isEqualTo(PaymentStep.VERIFY);
        assertThat(gate.paymentDocument(caller, auth)).as("넘긴 뒤").isEmpty();
        assertThat(gate.claimPaymentWindow(caller)).as("넘긴 뒤").isEmpty();
        assertThat(gate.checkingOrders(caller, auth).orElseThrow().body()).as("넘긴 뒤에는 주문 내역을 본다").doesNotContainKey("payment_window");
    }


    @Test
    @DisplayName("새 창이 열리지 않은 제출에서는 주문서가 아니라 옮겨 간 결제 문서만 받고, 제출 뒤 비서가 화면을 옮긴 브라우저의 문서는 다시 제출할 때까지 받지 않는다")
    void paymentDocumentOnlyFollowsTheSite() {
        var execution = mock(AgentExecution.class);
        var submissions = mock(PurchaseSubmissions.class);
        var preparation = mock(PurchasePreparationGrants.class);
        var acts = mock(BrowserPageActs.class);
        var tabs = mock(BrowserTabControl.class);
        var caller = clickCaller(execution);
        BrowserKey browserKey = caller.browserKey();
        var gate = new BrowserPurchaseGrant(null, preparation, tabs, acts, RESOURCES, mock(DelegationOutput.class), submissions, new BrowserToolSites());
        var order = new PurchaseSubmissions.Order(UUID.randomUUID(), 1L, "영화", "극장", List.of(), List.of(), 1, 0, "토스페이", null, 1000, 1000, true);
        var bound = new Bound(order.offerId(), 1L, "T1", Instant.EPOCH, "S1");
        when(preparation.usesChoice(execution)).thenReturn(true);
        when(preparation.registered(execution)).thenReturn(true);
        when(preparation.allows(7L, caller.executionId(), caller.originExecution().conversationId())).thenReturn(true);
        when(tabs.screenSince(browserKey)).thenReturn(Optional.of(Instant.EPOCH));
        when(tabs.tabIds(browserKey)).thenReturn(Optional.of(Set.of("T1")));
        when(tabs.ledMoves(browserKey)).thenReturn(Optional.of(0L));
        when(tabs.ledActs(any())).thenReturn(LedActs.NONE);
        when(preparation.bind(eq(execution), eq("T1"), eq(Instant.EPOCH), eq("S1"), anyBoolean())).thenReturn(Optional.of(bound));
        when(submissions.claim(execution, bound, order)).thenReturn(Optional.of(new PurchaseSubmissions.Claim(1L, UUID.randomUUID())));
        when(acts.assigned(eq(browserKey), any(), any(), any(), any(), any(), any())).thenReturn(new PageActResult(PageActStatus.DONE, 1, "T1", null));
        var sheet = paymentScreen("shop.example.com", "S1", "1");
        var redrawn = paymentScreen("shop.example.com", "S1", "1");
        var moved = paymentScreen("pay.example.org", "S2", "2");
        Runnable submit = () -> {
            when(submissions.awaitingResult(execution)).thenReturn(false);
            gate.remember(caller, sheet);
            gate.submit(caller, PageActScreen.seen(sheet, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order, next -> sheet);
            when(submissions.awaitingResult(execution)).thenReturn(true);
        };

        submit.run();
        assertThat(gate.submittedTab(caller, "T1")).as("사람에게 넘길 수는 있다").isTrue();
        assertThat(gate.paymentDocument(caller, redrawn)).as("새 창이 열리지 않은 주문서").isEmpty();
        assertThat(gate.paymentDocument(caller, moved)).contains("example.com");
        when(tabs.ledMoves(browserKey)).thenReturn(Optional.of(1L));
        assertThat(gate.paymentDocument(caller, moved)).as("제출 뒤 비서가 화면을 옮겼다").isEmpty();

        submit.run();
        assertThat(gate.paymentDocument(caller, moved)).as("제출 전에 옮긴 것은 세지 않는다").isPresent();
        when(tabs.ledMoves(browserKey)).thenReturn(Optional.of(2L));
        assertThat(gate.paymentDocument(caller, moved)).isEmpty();
        var click = List.of(PageStep.click("e1"));
        assertThat(gate.confirm(caller, PageActScreen.seen(moved, List.of()), moved, click, mock(PageActLog.class)).body().toString())
            .as("결제 창에서 이어진 화면인지 모르면 확인도 누르지 않는다").contains("제출한 단추일 수 있다");

        submit.run();
        assertThat(gate.confirm(caller, PageActScreen.seen(redrawn, List.of()), redrawn, click, mock(PageActLog.class)).body().toString()).as("주문서의 제출 단추")
            .contains("제출한 단추일 수 있다");
        gate.claimPaymentWindow(caller);
        assertThat(gate.confirm(caller, PageActScreen.seen(moved, List.of()), moved, click, mock(PageActLog.class)).body().toString())
            .as("다른 호출이 같은 창의 요청 단추를 누르는 중").contains("제출한 단추일 수 있다");
        gate.releasePaymentWindow(caller);
        verify(acts, never()).assigned(any(), any(), any(), any(), any(), any(), isNull());
        gate.confirm(caller, PageActScreen.seen(moved, List.of()), moved, click, mock(PageActLog.class));
        gate.confirm(caller, PageActScreen.seen(moved, List.of()), moved, click, mock(PageActLog.class));
        verify(acts, times(1)).assigned(any(), any(), any(), any(), any(), any(), isNull());

        submit.run();
        assertThat(gate.paymentDocument(caller, moved)).isPresent();
        when(acts.assigned(any(), any(), any(), any(), any(), any(), any())).thenThrow(new IllegalStateException("lost"));
        assertThatThrownBy(submit::run).isInstanceOf(IllegalStateException.class);
        when(submissions.awaitingResult(execution)).thenReturn(true);
        assertThat(gate.paymentDocument(caller, moved)).as("다음 제출의 응답을 잃으면 앞 제출의 기록을 쓰지 않는다").isEmpty();
        assertThat(gate.claimConfirmation(caller)).isFalse();
    }


    @Test
    @DisplayName("제출 기록은 그 사용자와 맡은 일의 것이라, 다른 사람이나 다른 하위 작업의 호출은 결제 창을 채울 차례를 받지 못한다")
    void submittedPaymentBelongsToUserAndWork() {
        var execution = mock(AgentExecution.class);
        var submissions = mock(PurchaseSubmissions.class);
        var preparation = mock(PurchasePreparationGrants.class);
        var acts = mock(BrowserPageActs.class);
        var tabs = mock(BrowserTabControl.class);
        var caller = clickCaller(execution);
        BrowserKey browserKey = caller.browserKey();
        var otherWork = mock(AgentExecution.class);
        when(otherWork.subtaskId()).thenReturn(5L);
        var otherTask = clickCaller(otherWork);
        var otherUser = new McpCaller(new CurrentUser(8L, "other@example.com", "다른 사람", 1L, UserRole.MEMBER), execution, new McpCallContext("root", "root", "call"));
        var gate = new BrowserPurchaseGrant(null, preparation, tabs, acts, RESOURCES, mock(DelegationOutput.class), submissions, new BrowserToolSites());
        var order = new PurchaseSubmissions.Order(UUID.randomUUID(), 1L, "영화", "극장", List.of(), List.of(), 1, 0, "토스페이", null, 1000, 1000, true);
        var bound = new Bound(order.offerId(), 1L, "T1", Instant.EPOCH, "S1");
        when(preparation.usesChoice(any())).thenReturn(true);
        when(preparation.registered(execution)).thenReturn(true);
        when(preparation.allows(anyLong(), any(), any())).thenReturn(true);
        when(tabs.screenSince(any())).thenReturn(Optional.of(Instant.EPOCH));
        when(tabs.tabIds(browserKey)).thenReturn(Optional.of(Set.of("T1")));
        when(tabs.ledMoves(browserKey)).thenReturn(Optional.of(0L));
        when(tabs.ledActs(any())).thenReturn(LedActs.NONE);
        when(preparation.bind(eq(execution), eq("T1"), eq(Instant.EPOCH), eq("S1"), anyBoolean())).thenReturn(Optional.of(bound));
        when(submissions.claim(execution, bound, order)).thenReturn(Optional.of(new PurchaseSubmissions.Claim(1L, UUID.randomUUID())));
        when(acts.assigned(eq(browserKey), any(), any(), any(), any(), any(), any())).thenReturn(new PageActResult(PageActStatus.DONE, 1, "T1", null));
        var sheet = paymentScreen("shop.example.com", "S1", "1");
        var moved = paymentScreen("pay.example.org", "S2", "2");
        gate.remember(caller, sheet);
        gate.submit(caller, PageActScreen.seen(sheet, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order, next -> sheet);
        when(submissions.awaitingResult(any())).thenReturn(true);

        assertThat(otherTask.executionId()).as("실행 번호가 같아도 가린다").isEqualTo(caller.executionId());
        for (var other : List.of(otherTask, otherUser)) {
            assertThat(gate.submittedTab(other, "T1")).isFalse();
            assertThat(gate.paymentDocument(other, moved)).isEmpty();
            assertThat(gate.claimPaymentWindow(other)).isEmpty();
        }
        assertThat(gate.paymentDocument(caller, moved)).contains("example.com");
        assertThat(gate.claimPaymentWindow(caller)).as("다른 호출이 차례를 쓰지 않았다").contains("example.com");
    }


    @Test
    @DisplayName("누르기 전의 탭을 읽다 실패하면 제출을 기록하지 않고 결제 단추도 누르지 않는다")
    void failedTabReadLeavesNoSubmission() {
        var execution = mock(AgentExecution.class);
        var submissions = mock(PurchaseSubmissions.class);
        var preparation = mock(PurchasePreparationGrants.class);
        var acts = mock(BrowserPageActs.class);
        var tabs = mock(BrowserTabControl.class);
        var caller = clickCaller(execution);
        var gate = new BrowserPurchaseGrant(null, preparation, tabs, acts, RESOURCES, mock(DelegationOutput.class), submissions, new BrowserToolSites());
        var order = new PurchaseSubmissions.Order(UUID.randomUUID(), 1L, "영화", "극장", List.of(), List.of(), 1, 0, "토스페이", null, 1000, 1000, true);
        when(preparation.usesChoice(execution)).thenReturn(true);
        when(preparation.allows(anyLong(), any(), any())).thenReturn(true);
        when(tabs.screenSince(any())).thenReturn(Optional.of(Instant.EPOCH));
        when(tabs.tabIds(any())).thenThrow(new IllegalStateException("browser lookup failed"));
        when(preparation.bind(eq(execution), eq("T1"), eq(Instant.EPOCH), eq("S1"), anyBoolean()))
            .thenReturn(Optional.of(new Bound(order.offerId(), 1L, "T1", Instant.EPOCH, "S1")));
        var sheet = paymentScreen("shop.example.com", "S1", "1");
        gate.remember(caller, sheet);

        assertThatThrownBy(() -> gate.submit(caller, PageActScreen.seen(sheet, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order, next -> sheet))
            .isInstanceOf(IllegalStateException.class);

        verify(submissions, never()).claim(any(), any(), any());
        verifyNoInteractions(acts);
    }


    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("결제 단추가 다른 사이트로 가는 링크면 그 누르기가 옮긴 한 번만 빼고, 그동안 다른 이동이 겹쳤으면 결제 문서로 보지 않는다. 누르는 도중 확인 창에 막힌 제출도 같다")
    void ownLinkIsTheOnlyMoveAllowedWhileSubmitting(boolean stoppedByDialog) {
        for (long overlapped : List.of(0L, 1L)) {
            var execution = mock(AgentExecution.class);
            var submissions = mock(PurchaseSubmissions.class);
            var preparation = mock(PurchasePreparationGrants.class);
            var acts = mock(BrowserPageActs.class);
            var tabs = mock(BrowserTabControl.class);
            var caller = clickCaller(execution);
            var gate = new BrowserPurchaseGrant(null, preparation, tabs, acts, RESOURCES, mock(DelegationOutput.class), submissions, new BrowserToolSites());
            var order = new PurchaseSubmissions.Order(UUID.randomUUID(), 1L, "영화", "극장", List.of(), List.of(), 1, 0, "토스페이", null, 1000, 1000, true);
            var bound = new Bound(order.offerId(), 1L, "T1", Instant.EPOCH, "S1");
            when(preparation.usesChoice(execution)).thenReturn(true);
            when(preparation.registered(execution)).thenReturn(true);
            when(preparation.allows(anyLong(), any(), any())).thenReturn(true);
            when(tabs.screenSince(any())).thenReturn(Optional.of(Instant.EPOCH));
            when(tabs.ledMoves(any())).thenReturn(Optional.of(4L));
            when(tabs.ledActs(any())).thenReturn(LedActs.NONE);
            when(preparation.bind(eq(execution), eq("T1"), eq(Instant.EPOCH), eq("S1"), anyBoolean())).thenReturn(Optional.of(bound));
            when(submissions.claim(execution, bound, order)).thenReturn(Optional.of(new PurchaseSubmissions.Claim(1L, UUID.randomUUID())));
            when(acts.assigned(any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
                when(tabs.ledMoves(any())).thenReturn(Optional.of(5L + overlapped));
                return stoppedByDialog ? new PageActResult(PageActStatus.STOPPED, 0, "T1", null)
                    .with(new PageDialogs(new PageDialog("confirm", "결제하시겠습니까?", "T1", false), List.of()))
                    : new PageActResult(PageActStatus.DONE, 1, "T1", null);
            });
            var sheet = new ScreenRead("T1", new PageRead(PageReadStatus.OK, "shop.example.com", "주문서", "", false,
                List.of(Map.of("ref", "e1", "kind", "link", "label", "결제하기", "delegatable", true, "destination", "https://pay.example.org/")),
                false, "S1", "", true, false), null, "https://shop.example.com/", "1");
            gate.remember(caller, sheet);
            gate.submit(caller, PageActScreen.seen(sheet, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order, next -> sheet);
            when(submissions.awaitingResult(execution)).thenReturn(true);

            assertThat(gate.paymentDocument(caller, paymentScreen("pay.example.org", "S2", "2")).isPresent()).as("겹친 이동 " + overlapped).isEqualTo(overlapped == 0);
        }
    }


    private static ScreenRead paymentScreen(String site, String document, String opened) {
        return new ScreenRead("T1", new PageRead(PageReadStatus.OK, site, "화면", "", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "결제하기", "delegatable", true),
                Map.of("ref", "e2", "kind", "link", "label", "다음", "destination", "https://" + site + "/next"),
                Map.of("ref", "e3", "kind", "link", "label", "이벤트", "destination", "https://event.example.net/")),
            false, document, "", true, false), null, "https://" + site + "/", opened);
    }
}
