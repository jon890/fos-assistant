package com.bifos.assistant.mcp.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.mcp.browser.application.HandoffShownCodes;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.mcp.browser.application.McpBrowserRetries;
import com.bifos.assistant.mcp.browser.application.MoneyPressGate;
import com.bifos.assistant.mcp.browser.application.MoneyActionJudge;
import com.bifos.assistant.mcp.browser.application.dto.MoneyPress;
import com.bifos.assistant.mcp.application.port.PurchaseTabGrants;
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
import com.bifos.assistant.browser.application.dto.DialogAnswer;
import com.bifos.assistant.browser.application.dto.PageClick;
import com.bifos.assistant.browser.login.application.dto.PaymentIdentityOutcome;
import com.bifos.assistant.mcp.tool.payment.application.dto.DialogAnswerCall;
import com.bifos.assistant.mcp.tool.payment.application.McpPurchaseDialogTool;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialog;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.LedActs;
import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import com.bifos.assistant.browser.runcard.application.BrowserRunFrames;
import com.bifos.assistant.browser.simpleauth.application.PaymentIdentities;
import com.bifos.assistant.orchestration.trace.application.RunWorkLogs;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserRefusalNotices;
import com.bifos.assistant.mcp.application.port.BrowserTabRequests;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffGuard;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants.Bound;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions;
import com.bifos.assistant.mcp.application.port.SimpleAuthRequests;
import com.bifos.assistant.mcp.browser.application.BrowserOwnedSites;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.mcp.browser.application.BrowserReadNotices;
import com.bifos.assistant.mcp.browser.application.BrowserSiteTerms;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.mcp.browser.application.LoginScreenGuard;
import com.bifos.assistant.mcp.browser.application.McpBrowserClicks;
import com.bifos.assistant.mcp.browser.application.TestBrowserScopes;
import com.bifos.assistant.mcp.tool.payment.application.dto.PaymentStep;
import com.bifos.assistant.mcp.tool.payment.application.McpPaymentIdentityTool;
import com.bifos.assistant.mcp.tool.payment.application.PaymentOpenedWindows;
import com.bifos.assistant.mcp.payment.application.McpPaymentTools;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.proactive.check.application.BrowserStartPolicy;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.orchestration.delegation.application.DelegationOutput;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * 결제를 보낸 뒤의 상태마다 비서에게 안내한 도구를 실제로 부르면 받아 주는지 본다(docs/features/connectors/purchase-flow/design.md). 안내를 고르는 쪽과 받아 주는
 * 쪽을 따로 모의하면 둘이 어긋나도 드러나지 않으므로, 구매 판정과 화면 도구, 넘기기 도구, 본인 정보 도구는 모두 실제 코드다. 브라우저와 저장만 대역이다.
 */
class PaymentStepGuidanceTest {
    /** 비서가 확인 단추에 돈이 나간다고 적은 값이다. 보낸 결제의 확인이면 새 구매로 보아 막지 않아야 한다. */
    private static final MoneyPress PAYS = new MoneyPress(MoneyPress.Kind.PAYMENT, true, "결제를 확정한다");
    private static final MoneyPress MONEY = new MoneyPress(MoneyPress.Kind.NONE, false, "약관을 연다");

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
    /** 사이트가 앱에 넣으라고 띄운 코드가 보인다. */
    private static final PageRead CODE = withCode("pay.example.org", false, "");
    /** 본인 확인을 마치고 잠긴 인증번호 칸이 남은 주문서다. */
    private static final PageRead SHEET_CODE = withCode("shop.example.com", true, "payment_submit:due");
    private static final PageRead BLOCKED = PageRead.failed(PageReadStatus.DIALOG_OPEN);


    /** 제출한 뒤의 상태다. 주문서는 T1 이고, 제출이 바로 연 탭은 PAY 다. */
    enum State {
        OPENED("제출이 새 창을 열었다", true, "PAY", "PAY", null, DUE, PaymentStep.IDENTITY),
        OPENED_CARD("제출이 연 창에 카드 번호 칸이 있다", true, "PAY", "PAY", null, CARD, PaymentStep.IDENTITY),
        OPENED_AUTH("제출이 연 창이 인증을 묻는다", true, "PAY", "PAY", null, AUTH, PaymentStep.IDENTITY),
        OPENED_UNPREPARED("본인 정보를 준비하지 않았는데 새 창이 열렸다", false, "PAY", "PAY", null, CARD, PaymentStep.IDENTITY),
        OPENED_CODE("제출이 연 창에 앱에 넣을 코드가 보인다", true, "PAY", "PAY", null, CODE, PaymentStep.IDENTITY),
        LATE_CHILD_CODE("늦게 열린 창이 앱에 넣을 코드를 보이는 창을 또 열었다", true, null, "NEXT", "PAY", CODE, PaymentStep.VERIFY),
        CODE_ON_SHEET("제출한 주문서에 본인 확인을 마친 인증번호가 남아 있다", false, null, "T1", null, SHEET_CODE, PaymentStep.SHEET),
        CHILD("제출이 연 창이 또 창을 열었다", true, "PAY", "NEXT", "PAY", AUTH, PaymentStep.IDENTITY),
        LATE("창이 늦게 열려 기록에는 주문서만 있다", true, null, "PAY", "T1", DUE, PaymentStep.IDENTITY),
        LATE_CHILD_AUTH("늦게 열린 창이 인증 창을 또 열었다", true, null, "NEXT", "PAY", AUTH, PaymentStep.VERIFY),
        LATE_CHILD_PAID_AUTH("늦게 열린 창이 연 인증 창에 결제 단추도 있다", true, null, "NEXT", "PAY", PAID_AUTH, PaymentStep.VERIFY),
        LATE_CHILD_PAYMENT("늦게 열린 창이 인증 없는 결제 창을 또 열었다", true, null, "NEXT", "PAY", DUE, PaymentStep.VERIFY),
        LATE_CHILD_CARD("늦게 열린 창이 카드 번호 칸이 있는 창을 또 열었다", true, null, "NEXT", "PAY", CARD, PaymentStep.VERIFY),
        SAME_TAB("주문서 탭이 결제 문서로 옮겨 갔다", true, null, "T1", null, DUE, PaymentStep.IDENTITY),
        SAME_TAB_UNPREPARED("본인 정보를 준비하지 않은 제출에서 주문서 탭이 옮겨 갔다", false, null, "T1", null, CARD, PaymentStep.IDENTITY),
        UNPREPARED_AUTH("본인 정보를 준비하지 않은 제출에서 늦게 열린 창이 인증 창을 열었다", false, null, "NEXT", "PAY", AUTH, PaymentStep.VERIFY),
        UNPREPARED_SHEET("본인 정보를 준비하지 않은 제출에서 주문서가 그대로 있다. 끼워진 결제 창이 떠 있을 수 있다", false, null, "T1", null, SHEET, PaymentStep.SHEET),
        PREPARED_SHEET("본인 정보를 준비한 제출에서도 주문서가 그대로 있다", true, null, "T1", null, SHEET, PaymentStep.SHEET),
        LED_SHEET("제출한 주문서가 그대로 보이지만 비서가 그 탭에서 주소를 열었다", false, null, "T1", null, SHEET, PaymentStep.ORDERS),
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
        PROMPT("결제 창이 글을 묻는 확인 창에 막혔다", true, "PAY", "PAY", null, BLOCKED, PaymentStep.VERIFY),
        CONFIRM("결제 창이 확인과 취소를 고르는 창에 막혔다", true, "PAY", "PAY", null, BLOCKED, PaymentStep.VERIFY),
        PROMPT_CHILD("늦게 열린 창이 또 연 인증 창이 글을 묻는 창에 막혔다", true, null, "NEXT", "PAY", BLOCKED, PaymentStep.VERIFY),
        CONFIRM_SHEET("주문서가 확인과 취소를 고르는 창에 막혔다", false, null, "T1", null, BLOCKED, PaymentStep.VERIFY),
        CONFIRM_NEW_SHEET("제출이 연 창에 뜬 주문서가 확인과 취소를 고르는 창에 막혔다", true, "PAY", "PAY", null, BLOCKED, PaymentStep.ORDERS),
        CONFIRM_SHOP("주문서 탭이 주문한 사이트의 다른 화면으로 간 뒤 확인 창에 막혔다", false, null, "T1", null, BLOCKED, PaymentStep.ORDERS),
        LED_CONFIRM("비서가 연 다른 쇼핑몰의 화면이 확인 창에 막혔다", true, "PAY", "PAY", null, BLOCKED, PaymentStep.ORDERS);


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
            if (page == BLOCKED) {
                return this == CONFIRM_SHEET || this == CONFIRM_NEW_SHEET ? "https://shop.example.com/order?no=1"
                    : this == CONFIRM_SHOP ? "https://shop.example.com/next" : "https://auth.example.net/next";
            }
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
        "묶음 조작", at -> at.tools.act(at.caller, List.of(PageStep.click("e1")), false, false, false, null, MONEY),
        "결제 단추 앞 넘기기", at -> at.tools.act(at.caller, List.of(PageStep.click("e1")), true, true, true, null, MONEY),
        "구매 조작", at -> at.tools.purchase(at.caller, List.of(PageStep.click("e1")), false, MONEY),
        "다시 제출", at -> at.tools.submit(at.caller, List.of(PageStep.click("e1")), at.order, true, MONEY),
        "일반 넘기기", at -> at.payments.screen(at.caller, "identity", "current", null, null),
        "주문서 넘기기", at -> at.payments.handoff(at.caller, "current", PaymentHandoffs.Stage.ORDER_SHEET));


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
            if (state.page == BLOCKED && state.step == PaymentStep.VERIFY && !name.equals("일반 넘기기") && !name.equals("주문서 넘기기")) {
                assertThat(told).as(name).contains("unknown_screen").doesNotContain("browser_payment_identity");
            }
            if (told.contains("unknown_screen")) {
                // 창에 막힌 화면은 먼저 화면 넘기기로 이끌고, 결제를 보낸 뒤면 그 도구가 받아 주는 길로 이끈다
                told = at.payments.screen(at.caller, "unknown_screen", "current", "창에 답해 주세요", "확인 창에 막혔다").toString();
            }
            assertThat(guided(told)).as(name + ": " + told).isEqualTo(state.step);
            if (state.step == PaymentStep.SHEET) {
                assertThat(told).as(name + " 은 주문 내역보다 화면 확인을 먼저 시킨다").contains("먼저 browser_page_screenshot");
            } else if (state.step != PaymentStep.ORDERS) {
                assertThat(told).as(name + " 은 지금 탭을 옮기게 하지 않는다").doesNotContain("browser_page_open", "주문 내역을 열어");
            }
            String accepted = switch (state.step) {
                case IDENTITY -> at.identity("{\"handoff\":true}");
                case VERIFY, SHEET -> at.payments.handoff(at.caller, "current", PaymentHandoffs.Stage.VERIFY).toString();
                default -> "";
            };
            assertThat(accepted).as(name).doesNotContain("refused");
            verify(at.submissions, state.step == PaymentStep.ORDERS ? never() : times(1)).handVerification(any(), eq(state.tab));
        });
    }


    @Test
    @DisplayName("끼워진 결제 창이 결제 단추를 가려 주문서가 결제 화면으로 읽히지 않아도, 읽기와 넘기기는 주문 내역보다 사진 확인을 먼저 시키고 인증 넘기기를 받는다")
    void coveredSheetIsLookedAtFirst() {
        Fixture at = new Fixture(State.UNPREPARED_SHEET);
        at.cover("1");

        for (String told : List.of(at.read(), GUIDES.get("일반 넘기기").apply(at).toString(), GUIDES.get("주문서 넘기기").apply(at).toString())) {
            assertThat(guided(told)).as(told).isEqualTo(PaymentStep.SHEET);
            assertThat(told).contains("먼저 browser_page_screenshot");
        }
        assertThat(at.payments.handoff(at.caller, "current", PaymentHandoffs.Stage.VERIFY).toString()).doesNotContain("refused");
    }


    @Test
    @DisplayName("결제 신호가 없는 화면이 제출한 문서가 아니라 새로 열린 문서면 결제 창을 찾으라고 하지 않고 여느 화면으로 읽는다")
    void newDocumentWithoutPaymentSignalIsOrdinary() {
        Fixture at = new Fixture(State.UNPREPARED_SHEET);
        at.cover("2");

        assertThat(at.read().split("\"notice\"")[0]).contains("ok").doesNotContain("browser_page_screenshot", "VERIFY");
    }


    @ParameterizedTest(name = "{0}")
    @EnumSource(value = State.class, names = {"UNPREPARED_SHEET", "SAME_TAB", "OPENED_CARD"})
    @DisplayName("결제를 사람에게 넘긴 동안 결제 화면을 읽으면 주문 내역을 열거나 다시 넘기라고 하지 않고 사람이 마칠 때까지 기다리게 한다")
    void heldPaymentWaits(State state) {
        Fixture at = new Fixture(state);
        at.held.set(true);

        assertThat(at.read().split("\"notice\"")[0]).contains("이미 사람에게 넘겼다", "기다린다")
            .doesNotContain("주문 내역", "VERIFY", "browser_payment_identity", "payment_handoff_required", "browser_page_screenshot");
    }


    @ParameterizedTest(name = "{0}")
    @EnumSource(value = State.class, names = {"RELOADED", "RELOADED_UNPREPARED", "RELOADED_IN_WINDOW", "REOPENED", "LED_SHOP", "LED_SHEET", "LED_OTHER_SHOP", "BACK_ON_SHEET"})
    @DisplayName("새로 고쳤거나 다시 열린 주문서, 비서가 옮긴 화면, 새 창을 연 제출의 주문서는 인증 넘기기를 바로 불러도 사람에게 넘기지 않는다")
    void changedSheetIsNotHanded(State state) {
        Fixture at = new Fixture(state);

        assertThat(at.payments.handoff(at.caller, "current", PaymentHandoffs.Stage.VERIFY).toString()).contains("refused");

        verify(at.submissions, never()).handVerification(any(), any());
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
            assertThat(told).contains("refused", state.step == PaymentStep.VERIFY || state.step == PaymentStep.SHEET ? "VERIFY" : state.page == BLOCKED ? "다른 탭에서 주문 내역" : "browser_page_read");
            verify(at.submissions, never()).handVerification(any(), anyString());
        }
    }


    @ParameterizedTest(name = "{0}")
    @EnumSource(State.class)
    @DisplayName("화면 읽기가 필수 약관까지 적으라고 하면 본인 정보 도구가 약관을 함께 받고, 넣을 수 없다고 하면 값도 약관도 보내지 않는다")
    void guidedTermsAreAccepted(State state) {
        Fixture at = new Fixture(state);
        boolean guided = at.read().contains("결제에 꼭 필요한 필수 약관을 적어");

        String told = at.identity("{\"fields\":[{\"ref\":\"e1\",\"kind\":\"phone\"}],\"submit\":\"e2\",\"agree\":[\"e3\"]}");

        if (List.of(State.OPENED, State.OPENED_AUTH, State.CHILD, State.SAME_TAB).contains(state)) {
            assertThat(guided).isTrue();
        }
        if (guided) {
            assertThat(told).contains("approval_requested");
        }
        verify(at.identities, guided ? times(1) : never()).request(any(), any(), any(), any(), any(), eq(List.of("e3")), any());
    }


    @Test
    @DisplayName("요청 단추가 인증 창을 열면 그 창을 넘기고, 다시 불러도 결제 창에도 새 창에도 값을 넣거나 요청하지 않는다")
    void openedWindowIsHandedOnce() {
        Fixture at = new Fixture(State.OPENED);
        var pay = new CdpTarget("PAY", "", "https://pay.example.org/");
        when(at.tabs.windows(any())).thenReturn(Optional.of(List.of(pay)),
            Optional.of(List.of(pay, new CdpTarget("AUTH", "", "https://auth.example.org/", "PAY"))));
        String fill = "{\"fields\":[{\"ref\":\"e1\",\"kind\":\"phone\"}],\"submit\":\"e2\"}";

        assertThat(at.identity(fill)).contains("window_opened");
        assertThat(at.identity(fill)).contains("refused");

        verify(at.submissions).handOpenedWindow(at.execution, "AUTH");
        verify(at.submissions, never()).handAppApproval(any(), any());
        verify(at.identities, times(1)).request(any(), any(), any(), any(), any(), any(), any());
    }


    @ParameterizedTest(name = "{0}")
    @EnumSource(State.class)
    @DisplayName("결제를 한 번 더 묻는 확인을 누르라고 안내한 화면에서만 그 확인을 받고, 한 번 누른 뒤에는 안내하지도 받지도 않는다")
    void guidedConfirmationIsAcceptedOnce(State state) {
        Fixture at = new Fixture(state);
        List<PageStep> press = List.of(PageStep.click("e1"));
        boolean guided = at.tools.purchase(at.caller, press, false, MONEY).toString().contains("confirms_payment=true");
        boolean ordinary = state == State.COMPLETED;
        if (!ordinary) {
            // 결제 신호가 없는 화면의 읽기는 여느 화면과 같아 확인을 따로 알리지 않는다
            assertThat(at.read().contains("confirms_payment=true")).as("화면 읽기와 구매 조작의 안내가 같다").isEqualTo(guided);
        }
        if (List.of(State.OPENED, State.SAME_TAB, State.UNPREPARED_SHEET, State.BACK_ON_SHEET, State.SUBDOMAIN_SAME_TAB).contains(state)) {
            assertThat(guided).isTrue();
        }
        if (state.step == PaymentStep.ORDERS && !(state.page == SHEET && "T1".equals(state.tab))) {
            assertThat(guided).as("주문 내역을 볼 화면은 제출한 주문서 그대로일 때만 확인을 받는다").isFalse();
        }

        String told = at.tools.purchase(at.caller, press, true, PAYS).toString();

        if (guided) {
            assertThat(told).contains("\"done\":1");
            String again = at.tools.purchase(at.caller, press, true, PAYS).toString();
            assertThat(again).as("확인을 쓴 뒤").doesNotContain("\"done\":1", "confirms_payment=true");
            assertThat(guided(again)).as("확인을 써도 다음 일은 그대로다").isEqualTo(state.step);
            if (!ordinary) {
                assertThat(at.read()).as("확인을 쓴 뒤").doesNotContain("confirms_payment=true");
                assertThat(guided(at.read())).as("확인을 써도 다음 일은 그대로다").isEqualTo(state.step);
            }
        }
        // 한 번은 결제 제출이다
        verify(at.acts, times(guided ? 2 : 1)).assigned(any(), any(), any(), any(), any(), any(), any());
    }


    @ParameterizedTest(name = "{0}")
    @EnumSource(value = State.class, names = {"PROMPT", "PROMPT_CHILD", "CONFIRM", "CONFIRM_SHEET"})
    @DisplayName("결제를 보낸 뒤 뜬 확인 창은 안내한 도구로 한 번 수락하고, 답할 수 없는 창이나 두 번째 수락은 거절하며 알린 결제 넘기기가 받아 준다")
    void guidedDialogAnswerIsAcceptedOnce(State state) {
        Fixture at = new Fixture(state);
        assertThat(at.read()).contains("browser_dialog_answer");
        boolean answerable = !state.name().startsWith("PROMPT");

        if (answerable) {
            assertThat(at.answer()).contains("accepted");
        }

        assertThat(at.answer()).contains("refused", "VERIFY");
        assertThat(at.payments.handoff(at.caller, "current", PaymentHandoffs.Stage.VERIFY).toString()).doesNotContain("refused");
        verify(at.tabs, answerable ? times(1) : never()).answerDialog(any(), any(), any(), any(), any(), anyBoolean());
        verify(at.submissions, times(1)).handVerification(any(), eq(state.tab));
    }


    @ParameterizedTest(name = "{0}")
    @EnumSource(value = State.class, names = {"CONFIRM_NEW_SHEET", "CONFIRM_SHOP", "LED_CONFIRM"})
    @DisplayName("결제를 보낸 뒤 확인 창에 막힌 화면이 새로 열린 주문서일 수 있으면, 창에 답하지도 사람에게 넘기지도 않고 다른 탭에서 주문 내역을 확인하게 한다")
    void unsureDialogIsNeitherAcceptedNorHanded(State state) {
        Fixture at = new Fixture(state);

        for (String told : List.of(at.read(), at.answer(), at.identity("{\"handoff\":true}"),
            at.payments.handoff(at.caller, "current", PaymentHandoffs.Stage.VERIFY).toString(),
            at.payments.screen(at.caller, "unknown_screen", "current", "창에 답해 주세요", "확인 창에 막혔다").toString())) {
            assertThat(told).contains("다른 탭에서 주문 내역으로 결과를 확인").doesNotContain("VERIFY", "browser_dialog_answer", "handed_off");
        }
        verify(at.tabs, never()).answerDialog(any(), any(), any(), any(), any(), anyBoolean());
        verify(at.submissions, never()).handVerification(any(), any());
    }


    @ParameterizedTest(name = "{1}: {0}")
    @CsvSource({"OPENED,약관,OPENED_AUTH,VERIFY", "SAME_TAB,약관,SAME_TAB,VERIFY",
        "OPENED,페이지 안 확인,OPENED,IDENTITY", "SAME_TAB,페이지 안 확인,SAME_TAB,IDENTITY", "SUBDOMAIN_SAME_TAB,페이지 안 확인,SUBDOMAIN_SAME_TAB,VERIFY",
        "UNPREPARED_SHEET,페이지 안 확인,SHOP_PAYMENT,VERIFY",
        "CONFIRM,확인 창,OPENED,IDENTITY", "CONFIRM_SHEET,확인 창,SHOP_PAYMENT,VERIFY"})
    @DisplayName("필수 약관을 켜 인증을 요청하거나, 결제를 한 번 더 묻는 확인을 누르거나, 확인 창을 수락해 넘어간 화면은 비서가 옮긴 것이 아니라 결제의 다음 단계다")
    void paymentPressesKeepNextStep(State state, String press, State next, PaymentStep step) {
        Fixture at = new Fixture(state);
        at.recordActs(state);
        switch (press) {
            case "약관" -> assertThat(at.identity("{\"fields\":[{\"ref\":\"e1\",\"kind\":\"phone\"}],\"submit\":\"e2\",\"agree\":[\"e3\"]}")).contains("approval_requested");
            case "페이지 안 확인" -> assertThat(at.tools.purchase(at.caller, List.of(PageStep.click("e1")), true, MONEY).toString()).contains("\"done\":1");
            default -> assertThat(at.answer()).contains("accepted");
        }
        // 앱으로 요청한 뒤에는 승인을 기다리는 화면이 보인다
        boolean waiting = press.equals("약관");
        at.show(next, new PageRead(PageReadStatus.OK, next.page.site(), "다음 화면", "", false, List.of(), false, "다음 문서", "", !waiting, waiting, "", ""));

        assertThat(guided(at.read())).isEqualTo(step);
    }


    @Test
    @DisplayName("새 창이 열린 뒤 주문서에 새로 뜬 확인을 눌렀으면 같은 제출의 확인 창은 수락하지 않고, 확인 창을 수락했으면 주문서의 확인을 누르지 않는다")
    void pageConfirmationAndDialogShareOneUse() {
        State state = State.BACK_ON_SHEET;
        List<PageStep> press = List.of(PageStep.click("e1"));

        Fixture pressed = new Fixture(state);
        assertThat(pressed.tools.purchase(pressed.caller, press, true, MONEY).toString()).contains("\"done\":1");
        pressed.show(state, BLOCKED);
        assertThat(pressed.answer()).contains("refused", "한 번만 수락할 수 있고");
        verify(pressed.tabs, never()).answerDialog(any(), any(), any(), any(), any(), anyBoolean());

        Fixture answered = new Fixture(state);
        answered.show(state, BLOCKED);
        assertThat(answered.answer()).contains("accepted");
        answered.show(state, SHEET);
        assertThat(answered.read()).doesNotContain("confirms_payment=true");
        assertThat(guided(answered.read())).isEqualTo(PaymentStep.ORDERS);
        assertThat(answered.tools.purchase(answered.caller, press, true, MONEY).toString()).contains("checking_orders").doesNotContain("\"done\":1");
        // 제출한 한 번뿐이다
        verify(answered.acts, times(1)).assigned(any(), any(), any(), any(), any(), any(), any());
    }


    private static PaymentStep guided(String result) {
        // 읽기 결과의 notice 는 어느 화면에나 붙는 글이다
        String told = result.split("\"notice\"")[0];
        if (told.contains("제출한 주문서가 그대로 보인다")) {
            // 화면을 보고 넘길지 주문 내역을 열지 비서가 고르는 안내라 두 길이 함께 나온다
            assertThat(told).contains("VERIFY", "주문 내역을 열어 결과를 확인한다").doesNotContain("browser_payment_identity");
            return PaymentStep.SHEET;
        }
        boolean identity = told.contains("browser_payment_identity");
        boolean verify = told.contains("VERIFY");
        boolean orders = told.contains("주문 내역을 열어 결과를 확인한다") || told.contains("다른 탭에서 주문 내역으로 결과를 확인");
        assertThat(List.of(identity, verify, orders)).as("한 가지만 안내한다: " + told).containsOnlyOnce(true);
        return identity ? PaymentStep.IDENTITY : verify ? PaymentStep.VERIFY : PaymentStep.ORDERS;
    }


    private static PageRead withCode(String site, boolean payment, String rule) {
        return new PageRead(PageReadStatus.OK, site, "화면", "", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "확인", "delegatable", true, PageRead.FOLLOWS_SUBMIT, true),
                Map.of("ref", "e2", "kind", "input", "label", "인증번호", "readonly", true, PageRead.SHOWN_CODE, "1234-5678")),
            false, "S-code-" + site, "", payment, false, rule, "");
    }


    private static PageRead page(String site, boolean payment, boolean authentication, String rule) {
        return new PageRead(PageReadStatus.OK, site, "화면", "", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "확인", "delegatable", true, PageRead.FOLLOWS_SUBMIT, true)), false, "S-" + site, "", payment, authentication, rule, "");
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
        private final McpPurchaseDialogTool dialogs;
        private final PaymentIdentities identities = mock(PaymentIdentities.class);
        private final BrowserPageActs acts = mock(BrowserPageActs.class);
        /** 결제 넘기기가 열려 있는가. */
        private final AtomicBoolean held = new AtomicBoolean();


        private Fixture(State state) {
            var preparation = mock(PurchasePreparationGrants.class);
            var sites = new BrowserToolSites();
            var grant = new BrowserPurchaseGrant(mock(PurchaseTabGrants.class), preparation, tabs, acts, RESOURCES, mock(DelegationOutput.class), submissions, sites);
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
            when(tabs.openedBy(any(), eq("T1"))).thenReturn(Optional.of(state.opened != null || !"T1".equals(state.tab) ? Set.of("PAY") : Set.of()));
            submit(state, grant, preparation, acts);

            when(tabs.ledActs(any())).thenReturn(state.acts());
            when(tabs.openers(any())).thenReturn(state.opener == null ? Map.of() : Map.of(state.tab, state.opener));
            when(tabs.directlyOpenedBy(any(), any(), any()))
                .thenAnswer(call -> state.tab.equals(call.getArgument(1)) && call.getArgument(2).equals(state.opener));
            show(state, state.page);
            when(tabs.answerDialog(any(), any(), any(), any(), any(), anyBoolean())).thenReturn(DialogAnswer.ANSWERED);
            when(submissions.handAppApproval(any(), any())).thenReturn(true);
            when(submissions.handOpenedWindow(any(), any())).thenReturn(true);
            when(submissions.handBesideWindow(any(), any(), any())).thenReturn(true);
            when(identities.request(any(), any(), any(), any(), any(), any(), any())).thenReturn(PaymentIdentityOutcome.REQUESTED);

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
            var requests = mock(BrowserTabRequests.class);
            var guards = new StaticListableBeanFactory(Map.of("guard", (PaymentHandoffGuard)root -> held.get()));
            tools = new McpBrowserTabTools(control, tabs, requests, sites, frames, null, access, grant, logs, trail, ownedSites, guard,
                TestBrowserScopes.none(), new McpBrowserClicks(tabs, acts, ownedSites, guard, grant, sites, frames, trail, TestBrowserScopes.none(), RESOURCES, pages),
                RESOURCES, new McpBrowserActPlan(RESOURCES, null, guards.getBeanProvider(PaymentHandoffGuard.class), null), mock(BrowserSiteTerms.class), pages, new BrowserReadNotices(),
                new MoneyPressGate(new MoneyActionJudge(run -> Optional.empty()), grant, new McpBrowserRetries(), RESOURCES, sites));
            if (state.page == BLOCKED) {
                // 브라우저 서비스는 창에 막힌 화면을 누르지 않고 창을 알려 준다
                when(acts.click(any(), any(), any(), any(), anyBoolean())).thenReturn(new PageClick(PageClick.Status.PAGE_CHANGED, "",
                    new PageDialogs(dialog(state), List.of()), false));
            }
            var executions = mock(AgentExecutionRepository.class);
            when(executions.findById(any())).thenReturn(Optional.of(execution));
            payments = new McpPaymentTools(tools, mock(PaymentHandoffs.class), requests, executions, mock(SimpleAuthRequests.class),
                new ServiceTimeProperties("Asia/Seoul"), mock(HandoffShownCodes.class));
            identity = new McpPaymentIdentityTool(tools, grant, identities, mock(SimpleAuthRequests.class), new PaymentOpenedWindows(tabs));
            dialogs = new McpPurchaseDialogTool(tools, tabs, grant, RESOURCES);
            tools.read(caller);
        }


        /** 여기서부터 화면을 누르면 실제처럼 비서의 조작으로 적고, 결제를 보내는 누르기라고 알리면 뺀다. */
        private void recordActs(State state) {
            AtomicReference<LedActs> led = new AtomicReference<>(LedActs.NONE.watch());
            when(tabs.ledActs(any())).thenAnswer(call -> led.get());
            when(acts.assigned(any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
                led.updateAndGet(now -> now.with(state.tab, state.page.document(), Set.of("T1", "PAY", "NEXT")));
                return new PageActResult(PageActStatus.DONE, 1, state.tab, null);
            });
            doAnswer(call -> led.updateAndGet(now -> now.without(call.<ScreenRead>getArgument(1).tabId(), call.<ScreenRead>getArgument(1).read().document())))
                .when(tabs).paymentPressed(any(), any());
        }


        private void submit(State state, BrowserPurchaseGrant grant, PurchasePreparationGrants preparation, BrowserPageActs acts) {
            var bound = new Bound(order.offerId(), 1L, "T1", Instant.EPOCH, SHEET.document());
            when(preparation.bind(any(), any(), any(), any(), anyBoolean())).thenReturn(Optional.of(bound));
            when(submissions.claim(execution, bound, order)).thenReturn(Optional.of(new PurchaseSubmissions.Claim(1L, UUID.randomUUID())));
            when(submissions.handVerification(any(), any())).thenReturn(true);
            when(acts.assigned(any(), any(), any(), any(), any(), any(), any())).thenReturn(new PageActResult(PageActStatus.DONE, 1, "T1", state.opened));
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


        /** 그 상태의 탭에 이 화면이 보인다. */
        private void show(State state, PageRead page) {
            var screen = new ScreenRead(state.tab, page, null, page == SHEET || page == SHEET_CODE ? "https://shop.example.com/order?no=1" : state.url(), page == SHEET || page == SHEET_CODE ? "1" : "2")
                .with(page == BLOCKED ? new PageDialogs(dialog(state), List.of()) : PageDialogs.NONE);
            when(tabs.current(any())).thenReturn(Optional.of(new CdpTarget(state.tab, "", state.page == SHEET || state.page == SHEET_CODE ? "https://shop.example.com/order?no=1" : state.url())));
            when(tabs.read(any(), any(), any())).thenReturn(screen);
            when(tabs.readLeavingAlerts(any(), any(), any())).thenReturn(screen);
            when(tabs.readAssigned(any(), any(), any(), any(), any(), any())).thenReturn(assigned(screen));
        }


        /** 주문서 위를 끼워진 창이 덮어 결제 신호 없이 읽힌다. */
        private void cover(String document) {
            var screen = new ScreenRead("T1", COMPLETE, null, "https://shop.example.com/order?no=1", document).with(PageDialogs.NONE);
            when(tabs.read(any(), any(), any())).thenReturn(screen);
            when(tabs.readLeavingAlerts(any(), any(), any())).thenReturn(screen);
            when(tabs.readAssigned(any(), any(), any(), any(), any(), any())).thenReturn(assigned(screen));
        }


        /** 구매용 읽기다. 맡은 단추를 누를 수 있게 결제 단추와 결제 영역 규칙을 꺼서, 같은 화면도 결제 화면으로 읽히지 않는다. */
        private static ScreenRead assigned(ScreenRead screen) {
            PageRead read = screen.read();
            return new ScreenRead(screen.tabId(), new PageRead(read.status(), read.site(), read.title(), read.text(), read.textTruncated(), read.elements(),
                read.elementsTruncated(), read.document(), read.image(), false, read.authenticationRequired(), "", read.authenticationRule()), null, screen.documentUrl(),
                screen.documentOpened()).with(screen.dialogs());
        }


        private static PageDialog dialog(State state) {
            return new PageDialog(state.name().startsWith("PROMPT") ? "prompt" : "confirm", "결제를 진행할까요?", state.tab, false);
        }


        private String read() {
            return tools.read(caller).toString();
        }


        private String answer() {
            return dialogs.call(caller, new DialogAnswerCall("결제를 진행할까요?", true, true)).toString();
        }


        private String identity(String arguments) {
            return identity.call(caller, McpPaymentIdentityTool.callOf(JsonMapper.builder().build().readTree(arguments)).orElseThrow()).toString();
        }
    }


    /** 다른 일이 쓰지 않아 바로 차례를 받는 브라우저다. */
    private static BrowserTurnRequests grantedTurns() {
        BrowserTurnRequests turns = mock(BrowserTurnRequests.class);
        when(turns.request(any())).thenReturn(BrowserTurnAnswer.GRANTED);
        return turns;
    }
}
