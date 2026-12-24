package com.bifos.assistant.mcp.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserWorkPages;
import com.bifos.assistant.browser.application.UserBrowserRevival;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.application.dto.BrowserEndpoint;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageActScreen;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.dto.ReachableBrowser;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.application.dto.PageClick;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialog;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.LedActs;
import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import com.bifos.assistant.browser.runcard.application.BrowserRunFrames;
import com.bifos.assistant.browser.simpleauth.application.PaymentIdentities;
import com.bifos.assistant.orchestration.application.RunWorkLogs;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserRefusalNotices;
import com.bifos.assistant.mcp.application.port.BrowserTabRequests;
import com.bifos.assistant.mcp.application.port.EarlierLoginCards;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants.Bound;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions;
import com.bifos.assistant.mcp.application.port.SimpleAuthRequests;
import com.bifos.assistant.mcp.browser.application.BrowserOwnedSites;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.mcp.browser.application.BrowserSiteTerms;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.mcp.browser.application.LoginScreenGuard;
import com.bifos.assistant.mcp.browser.application.McpBrowserClicks;
import com.bifos.assistant.mcp.browser.application.TestBrowserScopes;
import com.bifos.assistant.mcp.browser.application.dto.PaymentStep;
import com.bifos.assistant.mcp.payment.application.McpPaymentIdentityTool;
import com.bifos.assistant.mcp.payment.application.McpPaymentTools;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.proactive.check.application.BrowserStartPolicy;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.orchestration.application.DelegationOutput;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.json.JsonMapper;

/**
 * 결제를 보낸 뒤의 상태마다 비서에게 안내한 도구를 실제로 부르면 받아 주는지 본다(docs/features/connectors/purchase-flow/design.md). 안내를 고르는 쪽과 받아 주는
 * 쪽을 따로 모의하면 둘이 어긋나도 드러나지 않으므로, 구매 판정과 화면 도구, 넘기기 도구, 본인 정보 도구는 모두 실제 코드다. 브라우저와 저장만 대역이다.
 */
class PaymentStepGuidanceTest {

    private static final McpBrowserTabDefinitions RESOURCES = new McpBrowserTabDefinitions();
    private static final PageRead DUE = page("pay.example.org", true, false, "payment_submit:due");
    private static final PageRead CARD = page("pay.example.org", true, false, "card_number");
    private static final PageRead AUTH = page("auth.example.net", false, true, "");
    private static final PageRead PAID_AUTH = page("auth.example.net", true, true, "payment_submit:due");
    private static final PageRead SHEET = page("shop.example.com", true, false, "payment_submit:due");
    private static final PageRead SUBDOMAIN = page("pay.shop.example.com", true, false, "payment_submit:due");
    private static final PageRead SHOP_DUE = page("shop.example.com", true, false, "payment_submit:due");
    private static final PageRead OTHER_SHOP = page("other.example.net", true, false, "payment_submit:due");
    private static final PageRead COMPLETE = page("shop.example.com", false, false, "");
    private static final PageRead BLOCKED = PageRead.failed(PageReadStatus.DIALOG_OPEN);


    /** 제출한 뒤의 상태다. 주문서는 T1 이고, 제출이 바로 연 탭은 PAY 다. */
    enum State {
        OPENED("제출이 새 창을 열었다", true, "PAY", "PAY", null, DUE, PaymentStep.IDENTITY),
        OPENED_CARD("제출이 연 창에 카드 번호 칸이 있다", true, "PAY", "PAY", null, CARD, PaymentStep.IDENTITY),
        OPENED_AUTH("제출이 연 창이 인증을 묻는다", true, "PAY", "PAY", null, AUTH, PaymentStep.IDENTITY),
        OPENED_UNPREPARED("본인 정보를 준비하지 않았는데 새 창이 열렸다", false, "PAY", "PAY", null, CARD, PaymentStep.IDENTITY),
        CHILD("제출이 연 창이 또 창을 열었다", true, "PAY", "NEXT", "PAY", AUTH, PaymentStep.IDENTITY),
        LATE("창이 늦게 열려 기록에는 주문서만 있다", true, null, "PAY", "T1", DUE, PaymentStep.IDENTITY),
        LATE_CHILD_AUTH("늦게 열린 창이 인증 창을 또 열었다", true, null, "NEXT", "PAY", AUTH, PaymentStep.VERIFY),
        LATE_CHILD_PAID_AUTH("늦게 열린 창이 연 인증 창에 결제 단추도 있다", true, null, "NEXT", "PAY", PAID_AUTH, PaymentStep.VERIFY),
        LATE_CHILD_PAYMENT("늦게 열린 창이 인증 없는 결제 창을 또 열었다", true, null, "NEXT", "PAY", DUE, PaymentStep.VERIFY),
        LATE_CHILD_CARD("늦게 열린 창이 카드 번호 칸이 있는 창을 또 열었다", true, null, "NEXT", "PAY", CARD, PaymentStep.VERIFY),
        SAME_TAB("주문서 탭이 결제 문서로 옮겨 갔다", true, null, "T1", null, DUE, PaymentStep.IDENTITY),
        SAME_TAB_UNPREPARED("본인 정보를 준비하지 않은 제출에서 주문서 탭이 옮겨 갔다", false, null, "T1", null, CARD, PaymentStep.IDENTITY),
        UNPREPARED_AUTH("본인 정보를 준비하지 않은 제출에서 늦게 열린 창이 인증 창을 열었다", false, null, "NEXT", "PAY", AUTH, PaymentStep.VERIFY),
        UNPREPARED_SHEET("본인 정보를 준비하지 않은 제출에서 주문서가 그대로 있다", false, null, "T1", null, SHEET, PaymentStep.ORDERS),
        PREPARED_SHEET("본인 정보를 준비한 제출에서도 주문서가 그대로 있다", true, null, "T1", null, SHEET, PaymentStep.ORDERS),
        SUBDOMAIN_SAME_TAB("준비하지 않은 제출에서 주문서 탭이 같은 사이트의 하위 도메인 결제 화면으로 갔다", false, null, "T1", null, SUBDOMAIN, PaymentStep.VERIFY),
        SUBDOMAIN_LATE("준비하지 않은 제출에서 늦게 열린 창이 같은 사이트의 하위 도메인 결제 화면이다", false, null, "PAY", "T1", SUBDOMAIN, PaymentStep.VERIFY),
        SUBDOMAIN_PREPARED("준비한 제출에서 주문서 탭이 하위 도메인 결제 화면으로 갔다", true, null, "T1", null, SUBDOMAIN, PaymentStep.IDENTITY),
        COMPLETED("주문서 탭이 주문 완료 화면으로 갔다", false, null, "T1", null, COMPLETE, PaymentStep.ORDERS),
        SHOP_PAYMENT("준비하지 않은 제출에서 주문서 탭이 주문한 사이트의 다른 경로 결제 화면으로 갔다", false, null, "T1", null, SHOP_DUE, PaymentStep.VERIFY),
        RELOADED("준비한 제출에서 주문서가 새로 고쳐졌거나 결제에 실패해 돌아왔다", true, null, "T1", null, SHOP_DUE, PaymentStep.ORDERS),
        RELOADED_UNPREPARED("준비하지 않은 제출에서 주문서가 새로 고쳐졌거나 결제에 실패해 돌아왔다", false, null, "T1", null, SHOP_DUE, PaymentStep.ORDERS),
        RELOADED_IN_WINDOW("제출이 연 창에 주문서가 다시 떴다", true, "PAY", "PAY", null, SHOP_DUE, PaymentStep.ORDERS),
        REOPENED("준비한 제출에서 비서가 주문서를 다시 열었다", true, null, "T1", null, SHOP_DUE, PaymentStep.ORDERS),
        REOPENED_UNPREPARED("준비하지 않은 제출에서 비서가 주문서를 다시 열었다", false, null, "T1", null, SHOP_DUE, PaymentStep.ORDERS),
        LED_SHOP("준비하지 않은 제출에서 비서가 주문한 사이트의 다른 주문 화면을 열었다", false, null, "T1", null, SHOP_DUE, PaymentStep.ORDERS),
        LED_OTHER_SHOP("준비한 제출에서 비서가 다른 쇼핑몰의 주문 화면을 열었다", true, null, "T1", null, OTHER_SHOP, PaymentStep.ORDERS),
        LED_OTHER_SHOP_UNPREPARED("준비하지 않은 제출에서 비서가 다른 쇼핑몰의 주문 화면을 열었다", false, null, "T1", null, OTHER_SHOP, PaymentStep.ORDERS),
        LED_WINDOW("비서가 결제 창이던 탭에서 다른 쇼핑몰의 주문 화면을 열었다", true, "PAY", "PAY", null, OTHER_SHOP, PaymentStep.ORDERS),
        LED_UNKNOWN("비서가 어느 탭을 옮겼는지 모른다", true, "PAY", "PAY", null, OTHER_SHOP, PaymentStep.ORDERS),
        LED_AUTH("비서가 연 화면이 인증을 묻는다", false, null, "T1", null, AUTH, PaymentStep.VERIFY),
        RETURNED("비서가 다른 탭의 화면을 옮겼다가 제출이 연 결제 창으로 돌아왔다", true, "PAY", "PAY", null, DUE, PaymentStep.IDENTITY),
        RETURNED_UNPREPARED("준비하지 않은 제출에서 비서가 다른 탭의 화면을 옮겼다가 결제 창으로 돌아왔다", false, "PAY", "PAY", null, DUE, PaymentStep.IDENTITY),
        RETURNED_LATE_CHILD("비서가 다른 탭의 화면을 옮겼다가 늦게 열린 창이 또 연 결제 창으로 돌아왔다", false, null, "NEXT", "PAY", DUE, PaymentStep.VERIFY),
        LINKED("준비한 제출에서 완료 화면의 비서가 같은 사이트의 주문 내역으로 갔다", true, null, "T1", null, SHOP_DUE, PaymentStep.ORDERS),
        LINKED_UNPREPARED("준비하지 않은 제출에서 완료 화면의 비서가 같은 사이트의 주문 내역으로 갔다", false, null, "T1", null, SHOP_DUE, PaymentStep.ORDERS),
        LINKED_WINDOW("비서가 결제 창에서 누른 것이 다른 화면으로 옮겼다", true, "PAY", "PAY", null, DUE, PaymentStep.ORDERS),
        LINKED_AUTH("비서가 눌러 옮긴 화면이 인증을 묻는다", true, null, "T1", null, AUTH, PaymentStep.VERIFY),
        LINKED_NEW_TAB("비서가 누른 링크가 주문 내역을 새 탭으로 열었다", false, null, "NEXT", "T1", SHOP_DUE, PaymentStep.ORDERS),
        LINKED_NEW_TAB_UNKNOWN("비서가 누른 링크가 연 탭을 알 수 없는 새 탭을 열었다", false, null, "NEXT", null, SHOP_DUE, PaymentStep.ORDERS),
        OLD_TAB("제출하기 전부터 열려 있던 탭이다", false, null, "OLD", null, OTHER_SHOP, PaymentStep.ORDERS),
        STAYED("비서가 결제 창에서 눌렀지만 문서가 바뀌지 않았다", true, "PAY", "PAY", null, DUE, PaymentStep.IDENTITY),
        STAYED_LATE_CHILD("비서가 누르기 전에 이미 열려 있던 결제 창이다", false, null, "NEXT", "PAY", DUE, PaymentStep.VERIFY),
        NEXT_STEP("본인 정보 도구가 누른 다음 단계로 결제 창이 넘어갔다", true, "PAY", "PAY", null, page("wallet.example.net", true, false, "payment_submit:due"),
            PaymentStep.IDENTITY),
        SHEET_AUTH("본인 정보를 준비하지 않은 제출에서 주문서가 인증을 묻는다", false, null, "T1", null, page("shop.example.com", false, true, ""), PaymentStep.VERIFY),
        BACK_ON_SHEET("새 창을 두고 주문서로 돌아왔다", true, "PAY", "T1", null, SHEET, PaymentStep.ORDERS),
        PROMPT("결제 창이 글을 묻는 확인 창에 막혔다", true, "PAY", "PAY", null, BLOCKED, null);


        private final String text;
        private final boolean prepared;
        private final String opened;
        private final String tab;
        private final String opener;
        private final PageRead page;
        private final PaymentStep step;


        State(String text, boolean prepared, String opened, String tab, String opener, PageRead page, PaymentStep step) {
            this.text = text;
            this.prepared = prepared;
            this.opened = opened;
            this.tab = tab;
            this.opener = opener;
            this.page = page;
            this.step = step;
        }


        /** 주문서의 주소는 {@code /order?no=1} 이다. 물음표와 # 뒤가 달라도 같은 주문서다. */
        private String url() {
            String path = page == SHEET ? "/order?no=1" : name().startsWith("RELOADED") || name().startsWith("REOPENED") ? "/order/?no=2#pay" : "/next";
            return "https://" + page.site() + path;
        }


        /** 제출 뒤 비서가 한 조작이다. 주소를 연 것은 문서가 없고, 누른 것은 누를 때의 문서를 적는다. */
        private LedActs acts() {
            LedActs none = LedActs.NONE.watch();
            Set<String> all = Set.of("T1", "PAY", "NEXT");
            if (this == LED_UNKNOWN) {
                return none.with(LedActs.ANY_TAB, null, all);
            }
            return switch (name().split("_")[0]) {
                case "LED", "REOPENED" -> none.with(tab, null, all);
                case "RETURNED" -> none.with("T1", null, all);
                case "LINKED" -> none.with(tab.equals("NEXT") ? "T1" : tab, "완료 화면의 문서", Set.of("T1", "PAY"));
                case "STAYED" -> none.with("PAY", DUE.document(), all);
                default -> none;
            };
        }


        @Override
        public String toString() {
            return text;
        }
    }


    /** 다음 할 일을 알려 주는 부름이다. */
    private static final Map<String, Function<Fixture, Map<String, Object>>> GUIDES = Map.of(
        "화면 읽기", at -> at.tools.read(at.caller),
        "누르기", at -> at.tools.click(at.caller, "e1"),
        "묶음 조작", at -> at.tools.act(at.caller, List.of(PageStep.click("e1")), false),
        "결제 단추 앞 넘기기", at -> at.tools.act(at.caller, List.of(PageStep.click("e1")), true, true),
        "구매 조작", at -> at.tools.purchase(at.caller, List.of(PageStep.click("e1"))),
        "다시 제출", at -> at.tools.submit(at.caller, List.of(PageStep.click("e1")), at.order),
        "일반 넘기기", at -> at.payments.screen(at.caller, "identity", "current", null, null),
        "주문서 넘기기", at -> at.payments.handoff(at.caller, "current", PaymentHandoffs.Stage.ORDER_SHEET, null));


    @ParameterizedTest(name = "{0}")
    @EnumSource(State.class)
    @DisplayName("결제를 보내고 끝나지 않은 상태마다, 어느 도구가 안내하든 안내한 도구를 부르면 실제로 받아 준다")
    void guidedToolAccepts(State state) {
        GUIDES.forEach((name, guide) -> {
            if (state == State.COMPLETED && !name.equals("구매 조작") && !name.equals("다시 제출")) {
                // 결제 화면이 아니라서 다른 도구는 여느 화면처럼 다룬다
                return;
            }
            Fixture at = new Fixture(state);
            String told = guide.apply(at).toString();
            if (state.step == null) {
                assertThat(told).as(name).doesNotContain("handoff=true", "VERIFY");
                if (!name.equals("주문서 넘기기")) {
                    assertThat(told).as(name).contains("직접 할게요");
                }
                return;
            }
            assertThat(guided(told)).as(name + ": " + told).isEqualTo(state.step);
            if (state.step != PaymentStep.ORDERS) {
                assertThat(told).as(name + " 은 지금 탭을 옮기게 하지 않는다").doesNotContain("browser_page_open", "주문 내역을 열어");
            }
            String accepted = switch (state.step) {
                case IDENTITY -> at.identity("{\"handoff\":true}");
                case VERIFY -> at.payments.handoff(at.caller, "current", PaymentHandoffs.Stage.VERIFY, null).toString();
                default -> "";
            };
            assertThat(accepted).as(name).doesNotContain("refused");
            verify(at.submissions, state.step == PaymentStep.ORDERS ? never() : times(1)).handVerification(any(), eq(state.tab));
        });
    }


    @Test
    @DisplayName("주문 완료 화면을 읽으면 결제 창으로 보고 사람에게 넘기라고 하지 않는다")
    void completedOrderIsReadAsOrdinaryScreen() {
        Fixture at = new Fixture(State.COMPLETED);

        assertThat(at.tools.read(at.caller).toString().split("\"notice\"")[0]).contains("ok")
            .doesNotContain("payment_handoff_required", "browser_payment_identity", "VERIFY");
    }


    @ParameterizedTest(name = "{0}")
    @EnumSource(State.class)
    @DisplayName("안내를 읽지 않고 본인 정보 도구를 바로 불러도 받아 주지 않는 화면이면 거절만 하지 않고 받아 주는 길을 알린다")
    void refusalNamesAcceptedTool(State state) {
        Fixture at = new Fixture(state);

        String told = at.identity("{\"handoff\":true}");

        if (state.step == PaymentStep.IDENTITY) {
            assertThat(told).contains("handed_off");
        } else {
            assertThat(told).contains("refused", state.step == PaymentStep.VERIFY ? "VERIFY" : "browser_page_read");
            verify(at.submissions, never()).handVerification(any(), anyString());
        }
    }


    private static PaymentStep guided(String result) {
        // 읽기 결과의 notice 는 어느 화면에나 붙는 글이다
        String told = result.split("\"notice\"")[0];
        boolean identity = told.contains("browser_payment_identity");
        boolean verify = told.contains("VERIFY");
        boolean orders = told.contains("주문 내역을 열어 결과를 확인한다");
        assertThat(List.of(identity, verify, orders)).as("한 가지만 안내한다: " + told).containsOnlyOnce(true);
        return identity ? PaymentStep.IDENTITY : verify ? PaymentStep.VERIFY : PaymentStep.ORDERS;
    }


    private static PageRead page(String site, boolean payment, boolean authentication, String rule) {
        return new PageRead(PageReadStatus.OK, site, "화면", "", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "결제하기", "delegatable", true)), false, "S-" + site, true, "", payment, authentication, rule);
    }


    /** 결제를 보낸 뒤 그 상태의 화면을 한 번 읽은 비서다. */
    private static final class Fixture {
        private final BrowserTabControl tabs = mock(BrowserTabControl.class);
        private final PurchaseSubmissions submissions = mock(PurchaseSubmissions.class);
        private final AgentExecution execution = mock(AgentExecution.class);
        private final McpCaller caller = new McpCaller(new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER), execution,
            new McpCallContext("fos-root", "fos-root", "call_1"));
        private final PurchaseSubmissions.Order order = new PurchaseSubmissions.Order(UUID.randomUUID(), 1L, "영화", "극장", List.of(), List.of(), 1, 0,
            "간편결제", null, 1000, 1000, true);
        private final McpBrowserTabTools tools;
        private final McpPaymentTools payments;
        private final McpPaymentIdentityTool identity;


        private Fixture(State state) {
            var preparation = mock(PurchasePreparationGrants.class);
            var acts = mock(BrowserPageActs.class);
            var sites = new BrowserToolSites();
            var grant = new BrowserPurchaseGrant(null, preparation, tabs, acts, RESOURCES, mock(DelegationOutput.class), submissions, sites);
            when(execution.id()).thenReturn(31L);
            when(execution.treeRootId()).thenReturn(30L);
            when(execution.conversationId()).thenReturn(12L);
            when(preparation.usesChoice(execution)).thenReturn(true);
            when(preparation.registered(execution)).thenReturn(true);
            when(preparation.allows(anyLong(), any(), any())).thenReturn(true);
            when(tabs.withScreenAccess(any(), any())).thenAnswer(call -> call.<Supplier<Object>>getArgument(1).get());
            when(tabs.screenSince(any())).thenReturn(Optional.of(Instant.EPOCH));
            when(tabs.tabIds(any())).thenReturn(Optional.of(Set.of("T1", "OLD")));
            when(tabs.ledMoves(any())).thenReturn(Optional.of(0L));
            submit(state, grant, preparation, acts);

            when(tabs.ledActs(any())).thenReturn(state.acts());
            when(tabs.openers(any())).thenReturn(state.opener == null ? Map.of() : Map.of(state.tab, state.opener));
            when(tabs.directlyOpenedBy(any(), any(), any()))
                .thenAnswer(call -> state.tab.equals(call.getArgument(1)) && call.getArgument(2).equals(state.opener));
            when(tabs.current(any())).thenReturn(Optional.of(new CdpTarget(state.tab, "", state.url())));
            var screen = new ScreenRead(state.tab, state.page, null, state.url(), state.page == SHEET ? "1" : "2");
            when(tabs.read(any(), any(), any())).thenReturn(screen);
            when(tabs.readLeavingAlerts(any(), any(), any())).thenReturn(screen);

            var ownedSites = mock(BrowserOwnedSites.class);
            when(ownedSites.sites(any())).thenReturn(Optional.of(List.of()));
            when(ownedSites.owns(any())).thenReturn(url -> false);
            var browsers = mock(UserBrowserRevival.class);
            when(browsers.ensureReachable(7L)).thenReturn(new ReachableBrowser(new BrowserEndpoint(11L, URI.create("http://192.0.2.10:9222"), "container"), false));
            var logs = mock(RunWorkLogs.class);
            when(logs.of(any(AgentExecution.class))).thenReturn(new WorkLogContext(7L, 1L, "아빠", null, 31L));
            var control = mock(BrowserAgentControl.class);
            when(control.status(any())).thenReturn(AgentControlStatus.ALLOWED);
            var access = new BrowserToolAccess(mock(BrowserStartPolicy.class), browsers, mock(BrowserRefusalNotices.class), mock(BrowserTurnRequests.class),
                TestBrowserScopes.none(), RESOURCES);
            var frames = mock(BrowserRunFrames.class);
            var trail = mock(TaskKnowledgeTrail.class);
            var guard = mock(LoginScreenGuard.class);
            var pages = new BrowserWorkPages();
            var requests = mock(BrowserTabRequests.class);
            tools = new McpBrowserTabTools(control, tabs, requests, sites, frames, null, access, grant, logs, trail, ownedSites, mock(EarlierLoginCards.class), guard,
                TestBrowserScopes.none(), new McpBrowserClicks(tabs, acts, ownedSites, guard, grant, sites, frames, trail, TestBrowserScopes.none(), RESOURCES, pages),
                RESOURCES, new McpBrowserActPlan(RESOURCES), mock(BrowserSiteTerms.class), pages);
            if (state == State.PROMPT) {
                // 브라우저 서비스는 창에 막힌 화면을 누르지 않고 창을 알려 준다
                when(acts.click(any(), any(), any(), any(), anyBoolean())).thenReturn(new PageClick(PageClick.Status.PAGE_CHANGED, "",
                    new PageDialogs(new PageDialog("prompt", "번호를 넣어 주세요"), List.of()), false));
            }
            var executions = mock(AgentExecutionRepository.class);
            when(executions.findById(any())).thenReturn(Optional.of(execution));
            payments = new McpPaymentTools(tools, mock(PaymentHandoffs.class), requests, executions);
            identity = new McpPaymentIdentityTool(tools, grant, mock(PaymentIdentities.class), mock(SimpleAuthRequests.class));
            tools.read(caller);
        }


        private void submit(State state, BrowserPurchaseGrant grant, PurchasePreparationGrants preparation, BrowserPageActs acts) {
            var bound = new Bound(order.offerId(), 1L, "T1", Instant.EPOCH, SHEET.document());
            when(preparation.bind(any(), any(), any(), any(), anyBoolean())).thenReturn(Optional.of(bound));
            when(submissions.claim(execution, bound, order)).thenReturn(Optional.of(new PurchaseSubmissions.Claim(1L, UUID.randomUUID())));
            when(submissions.handVerification(any(), any())).thenReturn(true);
            when(acts.assigned(any(), any(), any(), any(), any(), any())).thenReturn(new PageActResult(PageActStatus.DONE, 1, "T1", state.opened));
            var sheet = new ScreenRead("T1", SHEET, null, "https://shop.example.com/order?no=1", "1");
            grant.remember(caller, sheet);
            if (state.prepared) {
                grant.identityReady(caller, "example.com");
            }
            var sent = grant.submit(caller, PageActScreen.seen(sheet, List.of()), List.of(PageStep.click("e1")), mock(PageActLog.class), order, next -> null);
            assertThat(sent.refused()).isFalse();
            // 제출하면 구매 허락을 거두고 결과를 기다린다
            when(submissions.awaitingResult(execution)).thenReturn(true);
            when(preparation.bind(any(), any(), any(), any(), anyBoolean())).thenReturn(Optional.empty());
        }


        private String identity(String arguments) {
            return identity.call(caller, McpPaymentIdentityTool.callOf(JsonMapper.builder().build().readTree(arguments)).orElseThrow()).toString();
        }
    }
}
