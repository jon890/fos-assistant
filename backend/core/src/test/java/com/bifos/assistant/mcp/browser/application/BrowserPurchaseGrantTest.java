package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.browser.application.dto.PageActScreen;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.mcp.application.port.PurchaseTabGrants.Grant;
import com.bifos.assistant.mcp.browser.application.dto.PurchaseGrantDecision;
import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.BrowserTabs;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.PurchaseTabGrants;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Optional;

/** 구매 탭 허락이 지키는 조건만 보는지 본다(docs/features/connectors/purchase-flow/design.md 의 「PR1 구매 탭 허락」). */
class BrowserPurchaseGrantTest {
    private static final McpBrowserTabDefinitions RESOURCES = new McpBrowserTabDefinitions();
    private final BrowserPurchaseGrant judge = new BrowserPurchaseGrant(null, null, null, null, RESOURCES);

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
    @DisplayName("승인한 상품 화면에서 팝업 닫기, 승인한 옵션 고르기, 승인한 수량 넣기, 마지막 구매하기는 카드 없이 받는다")
    void grantsApprovedSteps() {
        PurchaseGrantDecision decision = judge.judge(GRANT, PRODUCT + "?NaPm=ct", READ, List.of(PageStep.click("e1"),
            PageStep.select("e2", "검정"), PageStep.type("e3", "2"), PageStep.click("e4")));
        assertThat(decision.granted()).isTrue();
        assertThat(decision.refusal()).isNull();
        assertThat(decision.allowHuman()).isTrue();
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
    @DisplayName("허락이 있으면 그 탭의 주소를 읽어 판정 때 주소와 마지막 결제 단추 허락을 실행에 넘기고 grant 결과를 낸다")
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
        when(tabs.list(7L, scope)).thenReturn(new BrowserTabs(true, List.of(new CdpTarget("T1", "상품", PRODUCT + "?NaPm=ct"))));
        when(acts.act(eq(7L), eq(VIEW), anyString(), any(), eq(false), eq(true), eq(PRODUCT + "?NaPm=ct"), eq(log), eq(scope)))
            .thenReturn(new PageActResult(PageActStatus.DONE, 2));
        List<PageStep> steps = List.of(PageStep.click("e1"), PageStep.click("e4"));

        var outcome = new BrowserPurchaseGrant(grants, mock(PurchasePreparationGrants.class), tabs, acts, RESOURCES).act(caller, VIEW, steps, false, log).orElseThrow();

        assertThat(outcome.refused()).isFalse();
        assertThat(outcome.body()).containsEntry("grant", "purchase").containsEntry("status", "done").containsEntry("done", 2);
        verify(acts).act(eq(7L), eq(VIEW), eq(READ.screen(List.of("e1", "e4"))), eq(steps), eq(false), eq(true), eq(PRODUCT + "?NaPm=ct"), eq(log), eq(scope));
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


    private static Object status(PurchaseGrantDecision decision) {
        assertThat(decision.granted()).isTrue();
        return decision.refusal() == null ? null : decision.refusal().get("status");
    }
}
