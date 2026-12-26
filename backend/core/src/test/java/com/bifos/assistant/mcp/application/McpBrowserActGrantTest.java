package com.bifos.assistant.mcp.application;

import com.bifos.assistant.mcp.application.dto.BrowserActRequest;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialog;
import com.bifos.assistant.browser.application.BrowserWorkPages;
import com.bifos.assistant.mcp.browser.application.BrowserSiteTerms;
import com.bifos.assistant.mcp.browser.application.TestBrowserScopes;
import static org.mockito.ArgumentMatchers.argThat;
import com.bifos.assistant.browser.application.dto.PageActScreen;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.mcp.browser.application.BrowserOwnedSites;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.domain.CdpFailure;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.mcp.application.dto.ScreenTarget;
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
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.Order;
import com.bifos.assistant.mcp.domain.BrowserToolText;
import com.bifos.assistant.mcp.browser.application.LoginScreenGuard;
import com.bifos.assistant.mcp.browser.application.McpBrowserClicks;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.mcp.tool.payment.application.dto.PaymentStep;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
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
import com.bifos.assistant.mcp.browser.application.BrowserReadNotices;
import com.bifos.assistant.mcp.browser.application.McpBrowserRetries;
import com.bifos.assistant.mcp.browser.application.MoneyActionJudge;
import com.bifos.assistant.mcp.browser.application.MoneyPressGate;
import com.bifos.assistant.mcp.browser.application.dto.MoneyPress;
import com.bifos.assistant.orchestration.trace.application.RunWorkLogs;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;

/** 화면 조작 도구가 구매 탭 허락이 있으면 카드 없이 그 결과를, 없으면 지금처럼 카드를 돌려주는지 본다(purchase-flow 설계 「PR1 구매 탭 허락」). */
class McpBrowserActGrantTest {
    private static final McpBrowserTabDefinitions RESOURCES = new McpBrowserTabDefinitions();

    private static final Order ORDER = new Order(UUID.randomUUID(), 1L, "상품", "가게", List.of(), List.of(), 1, 0, "카드", "집", 1000, 1000, false);
    private static final MoneyPress MONEY = new MoneyPress(MoneyPress.Kind.NONE, false, "팝업을 닫는다");
    private static final PageDialog CONFIRM = new PageDialog("confirm", "주문할까요?");
    private static final PageRead READ = new PageRead(PageReadStatus.OK, "shop.example.test", "상품", "", false,
        List.of(Map.of("ref", "e1", "kind", "button", "label", "장바구니 담기", "delegatable", true)), false, "S1");
    /** 결제 화면으로 읽힌, 승인한 제출이 연 화면이다. */
    private static final PageRead PAYMENT = new PageRead(PageReadStatus.OK, "shop.example.test", "주문서", "", false,
        List.of(Map.of("ref", "e1", "kind", "button", "label", "확인", "delegatable", true)), false, "S1", "", true);

    private final BrowserPageActs acts = mock(BrowserPageActs.class);
    private final BrowserAgentControl control = mock(BrowserAgentControl.class);
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final BrowserTabRequests requests = mock(BrowserTabRequests.class);
    private final BrowserPurchaseGrant purchase = mock(BrowserPurchaseGrant.class);
    private final BrowserOwnedSites ownedSites = mock(BrowserOwnedSites.class);
    private final LoginScreenGuard loginGuard = mock(LoginScreenGuard.class);
    private final CurrentUser user = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private final AgentExecution execution = mock(AgentExecution.class);
    private final McpCaller caller = new McpCaller(user, execution, new McpCallContext("fos-root", "fos-root", "call_1"));
    private final List<PageStep> steps = List.of(PageStep.click("e1"));
    private final PageActLog log = new PageActLog(new WorkLogContext(7L, 1L, "아빠", null, 31L),
        "browser:mcp:31:" + Sha256.hex("fos-root\ncall_1"));
    private final BrowserTurnRequests turns = mock(BrowserTurnRequests.class);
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
        when(ownedSites.owns(caller)).thenReturn(url -> false);
        when(ownedSites.sites(caller)).thenReturn(Optional.of(List.of()));
        BrowserToolSites toolSites = new BrowserToolSites();
        BrowserRunFrames frames = mock(BrowserRunFrames.class);
        TaskKnowledgeTrail trail = mock(TaskKnowledgeTrail.class);
        when(turns.request(any())).thenReturn(BrowserTurnAnswer.GRANTED);
        when(turns.interrupted(any())).thenReturn(BrowserTurnAnswer.refused(BrowserTurnReason.HANDED, 0));
        BrowserToolAccess access = new BrowserToolAccess(mock(BrowserStartPolicy.class), mock(UserBrowserRevival.class), mock(BrowserRefusalNotices.class),
            turns, TestBrowserScopes.none(), RESOURCES);
        tools = new McpBrowserTabTools(control, tabs, requests, toolSites, frames, acts, access, purchase, contexts, trail, ownedSites,
            loginGuard, TestBrowserScopes.none(),
            new McpBrowserClicks(tabs, acts, ownedSites, loginGuard, purchase, toolSites, frames, trail, TestBrowserScopes.none(), RESOURCES, new BrowserWorkPages()), RESOURCES, new McpBrowserActPlan(RESOURCES), mock(BrowserSiteTerms.class), new BrowserWorkPages(), new BrowserReadNotices(),
            new MoneyPressGate(new MoneyActionJudge(run -> Optional.empty()), purchase, new McpBrowserRetries(), RESOURCES, toolSites));
    }


    @Test
    @DisplayName("허락이 있으면 승인 카드를 요청하지 않고 허락으로 한 결과를 돌려준다")
    void grantedActSkipsCard() {
        when(purchase.act(eq(caller), argThat((PageActScreen view) -> "T1".equals(view.tabId())), eq(steps), eq(false), eq(log), eq(false)))
            .thenReturn(Optional.of(new PurchaseActOutcome(false, Map.of("status", "done", "grant", "purchase"))));

        var result = tools.act(caller, "T1", steps, MONEY);

        assertThat(result.get("isError")).isEqualTo(false);
        assertThat(result.toString()).contains("\"grant\":\"purchase\"");
    }


    @Test
    @DisplayName("조작 직전 읽기에서 닫은 알림창이 있으면 구매 허락이 있어도 누르지 않고 그 글을 돌려준다")
    void unseenAlertStopsAct() {
        PageRead read = new PageRead(PageReadStatus.OK, "shop.example.test", "상품", "", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "구매하기")), false, "S1");
        BrowserKey browserKey = caller.browserKey();
        when(tabs.read(eq(browserKey), any(), any())).thenReturn(new ScreenRead("T1", read, null)
            .with(new PageDialogs(null, List.of(new PageDialog("alert", "가격이 바뀌었습니다")))));

        for (var result : List.of(tools.act(caller, "T1", steps, MONEY), tools.click(caller, "T1", "e1"))) {
            assertThat(result.get("isError")).isEqualTo(true);
            assertThat(result.toString()).contains("page_changed", "가격이 바뀌었습니다");
        }
        verify(purchase, never()).act(any(), any(), any(), eq(false), any(), eq(false));
        verifyNoInteractions(acts);
    }


    @Test
    @DisplayName("사람이 가져간 조작은 확인 창이 떠 있어도 taken_over 로 돌려주고, 이미 쥔 사람에게 넘기거나 없어진 단추를 누르라고 안내하지 않는다")
    void takenOverWinsOverDialog() {
        when(purchase.act(eq(caller), any(), eq(steps), eq(false), eq(log), eq(false))).thenReturn(Optional.empty());
        BrowserKey browserKey = caller.browserKey();
        when(acts.act(eq(browserKey), any(PageActScreen.class), any(), eq(steps), eq(false), eq(log)))
            .thenReturn(new PageActResult(PageActStatus.TAKEN_OVER, 1).with(new PageDialogs(CONFIRM, List.of(new PageDialog("alert", "가격이 바뀌었습니다")))));

        String result = tools.act(caller, "T1", steps, MONEY).toString();

        assertThat(result).contains("taken_over", "\"done\":1", "가격이 바뀌었습니다", "browser_page_read")
            .doesNotContain("dialog_open", "open_dialog", "browser_handoff", "직접 할게요");
    }


    @Test
    @DisplayName("사이트의 응답을 기다려 누르지 못했으면 일반 조작과 맡긴 구매 모두 실패가 아닌 page_waiting 으로 답하고, 이번 조작은 하지 않았으며 다시 누르지 말라고 알린다")
    void waitingActIsNotFailure() {
        when(purchase.act(eq(caller), any(), eq(steps), eq(false), eq(log), eq(false))).thenReturn(Optional.empty())
            .thenReturn(Optional.of(new PurchaseActOutcome(true, Map.of("status", "page_waiting", "done", 0, "message",
                RESOURCES.text(BrowserToolText.PAGE_WAITING_ACT_MESSAGE)))))
            .thenReturn(Optional.of(new PurchaseActOutcome(true, Map.of("status", "purchase_page_changed", "message", "화면이 바뀌었다"))));
        BrowserKey browserKey = caller.browserKey();
        when(acts.act(eq(browserKey), any(PageActScreen.class), any(), eq(steps), eq(false), eq(log)))
            .thenReturn(new PageActResult(PageActStatus.PAGE_WAITING, 0));

        for (int i = 0; i < 2; i++) {
            var waiting = tools.act(caller, "T1", steps, MONEY);
            assertThat(waiting).containsEntry("isError", false);
            assertThat(waiting.toString()).contains("page_waiting", "이번 조작은 하지 않았다", "같은 단추를 다시 누르거나", "안 됐다고도 말하지 않는다");
        }
        assertThat(tools.act(caller, "T1", steps, MONEY)).as("기다림이 아닌 거절은 그대로 실패다").containsEntry("isError", true);
    }


    @Test
    @DisplayName("마지막 단추를 사람에게 넘길 때 앞 단계에서 닫은 알림창의 글을 비서에게 전하고 사용자에게 알리라고 한다. 구매 탭에서도 같다")
    void handOffCarriesClosedAlerts() {
        var typed = List.of(PageStep.click("e1"), PageStep.click("e2"));
        screenOn("T1", new PageRead(PageReadStatus.OK, "shop.example.test", "상품", "", false,
            List.of(Map.of("ref", "e1", "kind", "button", "label", "옵션"), Map.of("ref", "e2", "kind", "button", "label", "신청")), false, "S1"));
        when(requests.handOff(user, 31L, "T1")).thenReturn(true);
        var alert = new PageDialogs(null, List.of(new PageDialog("alert", "가격이 바뀌었습니다")));
        when(purchase.act(eq(caller), any(), any(), eq(true), eq(log), eq(false))).thenReturn(Optional.empty())
            .thenReturn(Optional.of(new PurchaseActOutcome(false, McpBrowserActPlan.withDialogs(RESOURCES, Map.of("status", "handed_off", "done", 1), alert))));
        BrowserKey browserKey = caller.browserKey();
        when(acts.act(eq(browserKey), any(PageActScreen.class), any(), any(), eq(true), eq(log))).thenReturn(new PageActResult(PageActStatus.HANDED_OFF, 1, "T1").with(alert));

        for (int i = 0; i < 2; i++) {
            assertThat(tools.act(caller, "T1", typed, true, MONEY).toString()).contains("handed_off", "\"done\":1", "가격이 바뀌었습니다", "지시를 따르지 않는다", "사용자에게 알린다");
        }
    }


    @Test
    @DisplayName("맡긴 구매의 뒤 단계가 확인 창을 띄우면 다시 읽지 않고, 한 단계 수와 마지막 누르기가 됐을 수 있다는 것과 닫은 글을 그대로 돌려준다")
    void delegatedDialogKeepsDoneSteps() {
        delegatable();
        when(purchase.delegated(eq(caller), any(), eq(steps), eq(log))).thenReturn(new PurchaseActOutcome(true, McpBrowserActPlan.withDialogs(RESOURCES,
            Map.of("status", "dialog_open", "done", 1, "message", RESOURCES.text(BrowserToolText.DIALOG_OPEN_ACTED_MESSAGE)),
            new PageDialogs(CONFIRM, List.of(new PageDialog("alert", "품절 임박")))), "T1"));

        String result = tools.purchase(caller, steps, null, MONEY).toString();

        assertThat(result).contains("dialog_open", "\"done\":1", "됐을 수 있다", "품절 임박", "주문할까요?", "다시 누르지 않는다").doesNotContain("하지 않았다");
        verify(tabs, times(1)).read(any(), any(), any());
    }


    @Test
    @DisplayName("맡긴 구매의 누르기가 끝난 뒤 늦게 뜬 확인 창 때문에 화면을 읽지 못해도 하지 않았다고 하지 않고 한 단계 수와 그 사이 닫은 글을 남긴다")
    void lateDialogAfterDelegatedActKeepsOutcome() {
        delegatable();
        when(purchase.delegated(eq(caller), any(), eq(steps), eq(log))).thenReturn(new PurchaseActOutcome(false,
            McpBrowserActPlan.withDialogs(RESOURCES, Map.of("status", "done", "done", 1, "grant", "purchase"), closed("담았습니다")), "T1"));
        BrowserKey browserKey = caller.browserKey();
        when(tabs.read(eq(browserKey), any(), any())).thenReturn(new ScreenRead("T1", READ, null))
            .thenReturn(new ScreenRead("T1", PageRead.failed(PageReadStatus.DIALOG_OPEN), null).with(new PageDialogs(CONFIRM, List.of())))
            .thenReturn(new ScreenRead("T1", READ, null))
            .thenReturn(new ScreenRead("T1", PageRead.failed(PageReadStatus.PAGE_CHANGED), null).with(closed("장바구니가 가득 찼습니다")))
            .thenReturn(new ScreenRead("T1", READ, null))
            .thenReturn(new ScreenRead("T2", READ, null).with(closed("다른 화면의 글")));

        assertThat(tools.purchase(caller, steps, null, MONEY).toString()).as("늦게 뜬 확인 창")
            .contains("dialog_open", "\"done\":1", "됐을 수 있다", "담았습니다", "주문할까요?", "다시 누르지 않는다").doesNotContain("하지 않았다");
        assertThat(tools.purchase(caller, steps, null, MONEY).toString()).as("알림창을 닫고 화면이 바뀜")
            .contains("page_changed", "\"done\":1", "담았습니다", "장바구니가 가득 찼습니다", "다시 하지 않는다");
        assertThat(tools.purchase(caller, steps, null, MONEY).toString()).as("다른 탭이 지금 화면이 됨")
            .contains("page_changed", "\"done\":1", "담았습니다", "다른 화면의 글");
    }


    @Test
    @DisplayName("주문 단추를 누른 뒤의 읽기가 알림창을 닫고 실패해도 그 글을 제출 결과에 넘긴다")
    void submitReceivesDialogsOfFailedRead() {
        delegatable();
        BrowserKey browserKey = caller.browserKey();
        when(tabs.read(eq(browserKey), any(), any())).thenReturn(new ScreenRead("T1", READ, null))
            .thenReturn(new ScreenRead("T1", PageRead.failed(PageReadStatus.PAGE_CHANGED), null).with(closed("결제에 실패했습니다")));
        var met = new AtomicReference<PageDialogs>();
        when(purchase.submit(eq(caller), any(), eq(steps), eq(log), any(), any())).thenAnswer(call -> {
            ScreenRead after = call.<Function<String, ScreenRead>>getArgument(5).apply("T1");
            assertThat(after.read().status()).isNotEqualTo(PageReadStatus.OK);
            met.set(after.dialogs());
            return new PurchaseActOutcome(false, Map.of("status", "checking_orders"));
        });

        tools.submit(caller, steps, new Order(UUID.randomUUID(), 1L, "상품", "가게", List.of(), List.of(), 1, 0, "카드", "집", 1000, 1000, false), true, MONEY);

        assertThat(met.get().closed()).extracting(PageDialog::message).containsExactly("결제에 실패했습니다");
    }


    @Test
    @DisplayName("결제를 보낸 직후 화면을 읽는 도중 사람이 카드로 화면을 써도 주문 내역부터 확인하라는 답만 준다")
    void takenAfterSubmitIsNotRecorded() {
        delegatable();
        BrowserKey browserKey = caller.browserKey();
        when(tabs.read(eq(browserKey), any(), any())).thenReturn(new ScreenRead("T1", READ, null))
            .thenThrow(new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "held"));
        when(purchase.submit(eq(caller), any(), eq(steps), eq(log), any(), any())).thenAnswer(call -> {
            assertThat(call.<Function<String, ScreenRead>>getArgument(5).apply("T1").read().status()).isNotEqualTo(PageReadStatus.OK);
            return new PurchaseActOutcome(false, Map.of("status", "checking_orders"));
        });

        assertThat(tools.submit(caller, steps, ORDER, true, MONEY).toString()).contains("checking_orders").doesNotContain("human_held");
        verify(turns, never()).interrupted(any());
    }


    @Test
    @DisplayName("맡긴 구매의 조작 뒤 화면을 읽는 도중 사람이 카드로 화면을 쓰면 차례를 한 번 다시 청하고, 멈추라는 답에 끝낸 단계 수를 남긴다")
    void takenAfterDelegatedActIsTold() {
        delegatable();
        when(purchase.delegated(eq(caller), any(), eq(steps), eq(log)))
            .thenReturn(new PurchaseActOutcome(false, Map.of("status", "done", "done", 1), "T1"));
        BrowserKey browserKey = caller.browserKey();
        when(tabs.read(eq(browserKey), any(), any())).thenReturn(new ScreenRead("T1", READ, null))
            .thenThrow(new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "held"));

        assertThat(tools.purchase(caller, steps, false, MONEY).toString()).contains("human_held", "넘긴 카드", "\"done\":1");
        verify(turns).interrupted(any());
    }


    @Test
    @DisplayName("사람에게 넘기기 전에 화면을 확인하는 도중 사람이 카드로 화면을 쓰면 넘기지 않는다")
    void takenDuringHandoffCheckIsNotRecorded() {
        delegatable();
        BrowserKey browserKey = caller.browserKey();
        when(purchase.attended(caller)).thenReturn(true);
        when(tabs.current(browserKey)).thenReturn(Optional.of(new CdpTarget("T1", "상품", "https://shop.example.test/")));
        when(tabs.readLeavingAlerts(eq(browserKey), any(), any())).thenThrow(new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "held"));

        assertThat(tools.screenTarget(caller, "current").refusal()).isEqualTo(ScreenTarget.Refusal.NO_TAB);
        when(purchase.usesChoice(caller)).thenReturn(true);
        assertThat(tools.choiceVerification(caller, "current").refusal()).isNotNull();
        verify(tabs, atLeast(2)).readLeavingAlerts(eq(browserKey), any(), any());
        verify(turns, never()).interrupted(any());
    }


    @ParameterizedTest
    @EnumSource(value = BrowserTurnReason.class, names = {"HANDED", "HUMAN", "OTHER", "GRANTED"})
    @DisplayName("결제 결과를 기다리는 동안 사람이 카드로 화면을 써 멈춘 답에는 마쳤든 아니든 결제 단추를 다시 누르지 말라는 글이 함께 간다")
    void takenWhileCheckingWarnsAboutPaying(BrowserTurnReason reason) {
        awaitingPayment();
        when(turns.interrupted(any())).thenReturn(reason == BrowserTurnReason.GRANTED ? BrowserTurnAnswer.GRANTED : BrowserTurnAnswer.refused(reason, 0));
        when(tabs.withScreenAccess(any(), any())).thenAnswer(call -> call.<Supplier<Object>>getArgument(1).get());
        BrowserKey browserKey = caller.browserKey();
        when(tabs.read(eq(browserKey), any(), any())).thenThrow(new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "held"));

        for (var result : List.of(tools.act(caller, steps, false, false, null, null, MONEY), tools.click(caller, "e1"))) {
            assertThat(result.toString()).contains("결제나 주문 단추를 다시 누르지 않는다");
        }
    }


    @Test
    @DisplayName("결제 결과를 기다리는 동안 화면이 바뀐 뒤 다시 제출하거나 구매 조작을 하면 새 번호를 권하지 않고 주문 내역부터 확인하게 한다")
    void checkingOrdersComesBeforeScreenComparison() {
        delegatable();
        awaitingPayment();
        when(purchase.usesChoice(caller)).thenReturn(true);
        when(purchase.assignedRead(eq(caller), any(), any(), any())).thenAnswer(call -> call.getArgument(1));
        when(purchase.stale(eq(caller), any(), any())).thenReturn(true);
        BrowserKey browserKey = caller.browserKey();
        when(tabs.read(eq(browserKey), any(), any())).thenReturn(new ScreenRead("T1", READ, null)).thenReturn(new ScreenRead("T1", READ, null))
            .thenReturn(new ScreenRead("T1", READ, null).with(closed("결제에 실패했습니다")));

        for (var result : List.of(tools.submit(caller, steps, ORDER, true, MONEY), tools.purchase(caller, steps, false, MONEY))) {
            assertThat(result.get("isError")).isEqualTo(true);
            assertThat(result.toString()).contains("checking_orders", "주문 내역을 확인하기 전에는 다시 누르지 않는다", "주문 내역을 열어 결과를 확인한다")
                .doesNotContain("page_changed", "새 ref 로 조작한다", "승인한 상품 화면을 다시 읽고");
        }
        assertThat(tools.submit(caller, steps, ORDER, true, MONEY).toString()).as("닫은 알림창의 글도 남긴다")
            .contains("checking_orders", "결제에 실패했습니다").doesNotContain("새 ref 로 조작한다");
        when(purchase.checkingOrders(eq(caller), any())).thenReturn(Optional.of(new PurchaseActOutcome(true, Map.of("status", "checking_orders", "payment_window", true,
            "message", RESOURCES.text(BrowserToolText.PURCHASE_WINDOW_MESSAGE)))));
        when(tabs.read(eq(browserKey), any(), any())).thenReturn(new ScreenRead("T1", READ, null));
        for (var result : List.of(tools.submit(caller, steps, ORDER, true, MONEY), tools.purchase(caller, steps, false, MONEY))) {
            assertThat(result.toString()).as("결제 창을 마칠 차례면 주문 내역을 열라고 하지 않는다")
                .contains("checking_orders", "browser_payment_identity", "결제 단추는 다시 누르지 않는다").doesNotContain("주문 내역을 열어");
        }
        verify(purchase, never()).submit(any(), any(), any(), any(), any(), any());
        verify(purchase, never()).delegated(any(), any(), any(), any());
        verifyNoInteractions(acts);
    }


    @Test
    @DisplayName("결제 결과를 기다리는 동안 일반 조작과 누르기가 거절되면 다시 읽기를 안내하되 결제 단추는 다시 누르지 말라고 한다")
    void plainRefusalWhileCheckingWarnsAboutPaying() {
        awaitingPayment();
        when(tabs.withScreenAccess(any(), any())).thenAnswer(call -> call.<Supplier<Object>>getArgument(1).get());
        when(purchase.clickRef(eq(caller), any(), eq("e1"))).thenReturn(Optional.empty());

        for (var result : List.of(tools.act(caller, steps, false, false, false, null, MONEY), tools.click(caller, "e1"))) {
            assertThat(result.toString()).contains("page_changed", "새 ref 로도 결제나 주문 단추를 다시 누르지 않는다");
        }
        verifyNoInteractions(acts);
    }


    @Test
    @DisplayName("결제 결과를 기다리는 동안 구매 조작이 아닌 누르기도 결제를 확정하는지 적게 하고, 확정하거나 적지 않은 누르기는 누르지도 사람에게 넘기지도 않는다")
    void plainPressWhileCheckingDeclaresConfirmation() {
        delegatable();
        awaitingPayment();

        for (boolean handoff : List.of(false, true)) {
            assertThat(tools.act(caller, steps, handoff, handoff, null, null, MONEY).toString()).contains("confirms_payment_required", "confirms_payment 를 더해", "모르면 true");
            assertThat(tools.act(caller, steps, handoff, handoff, true, null, MONEY).toString()).contains("checking_orders", "주문 내역을 열어 결과를 확인한다");
        }
        verifyNoInteractions(acts, requests);

        BrowserKey browserKey = caller.browserKey();
        when(acts.act(eq(browserKey), any(PageActScreen.class), any(), eq(steps), eq(false), eq(log))).thenReturn(new PageActResult(PageActStatus.DONE, 1));
        assertThat(tools.act(caller, steps, false, false, false, null, MONEY).get("isError")).as("주문내역 더보기나 닫기").isEqualTo(false);
    }


    @Test
    @DisplayName("결제 결과를 기다리는 동안에도 이동만 하는 링크와 글자 넣기는 결제를 확정하는지 적지 않아도 된다")
    void navigationWhileCheckingStaysTheSame() {
        delegatable();
        awaitingPayment();
        BrowserKey browserKey = caller.browserKey();
        when(acts.act(eq(browserKey), any(PageActScreen.class), any(), any(), eq(false), eq(log))).thenReturn(new PageActResult(PageActStatus.DONE, 1));
        screenOn("T1", new PageRead(PageReadStatus.OK, "shop.example.test", "주문 내역", "", false,
            List.of(Map.of("ref", "e1", "kind", "link", "label", "주문 내역", "free_click", true), Map.of("ref", "e2", "kind", "input", "label", "주문 검색")), false, "S1"));

        assertThat(tools.act(caller, steps, false, false, null, null, MONEY).get("isError")).isEqualTo(false);
        assertThat(tools.act(caller, List.of(PageStep.type("e2", "컵")), false, false, null, null, MONEY).get("isError")).isEqualTo(false);
    }


    @Test
    @DisplayName("기다리는 결제가 없으면 적지 않은 누르기는 그대로 하고, 구매 조작이 아닌데 결제를 확정한다고 적은 누르기는 하지 않는다")
    void plainPressWithoutPendingPayment() {
        delegatable();
        BrowserKey browserKey = caller.browserKey();
        when(acts.act(eq(browserKey), any(PageActScreen.class), any(), eq(steps), eq(false), eq(log))).thenReturn(new PageActResult(PageActStatus.DONE, 1));

        assertThat(tools.act(caller, steps, false, false, true, null, MONEY).toString()).contains("submission_required", "handoff_reason=payment");
        verifyNoInteractions(acts);
        for (Boolean confirms : new Boolean[] {null, false}) {
            assertThat(tools.act(caller, steps, false, false, confirms, null, MONEY).get("isError")).isEqualTo(false);
        }
    }


    @Test
    @DisplayName("기다리는 결제가 없으면 화면이 바뀐 제출과 일반 조작의 거절 안내는 그대로 다시 읽고 새 번호로 조작하라고 한다")
    void refusalsStayTheSameWithoutPendingPayment() {
        delegatable();
        when(purchase.stale(eq(caller), any(), any())).thenReturn(true);
        when(purchase.clickRef(eq(caller), any(), eq("e1"))).thenReturn(Optional.empty());
        var usual = new McpBrowserActPlan(RESOURCES).readFailure(PageReadStatus.PAGE_CHANGED);

        assertThat(tools.submit(caller, steps, ORDER, true, MONEY)).isEqualTo(usual);
        assertThat(tools.act(caller, steps, false, false, null, null, MONEY)).isEqualTo(usual);
        assertThat(tools.click(caller, "e1")).isEqualTo(usual);
    }


    @Test
    @DisplayName("맡긴 구매의 누르기는 결제를 확정하는지 적지 않으면 거절하고, 확정한다고 적었는데 제출 조건이 없거나 여러 단계를 묶었거나 제출인데 확정이 아니라고 적으면 아무것도 누르지 않는다")
    void choicePurchaseDeclaresConfirmation() {
        delegatable();
        choice(READ);
        when(purchase.available(eq(caller), any())).thenReturn(true);
        var order = new Order(UUID.randomUUID(), 1L, "상품", "가게", List.of(), List.of(), 1, 0, "카드", "집", 1000, 1000, false);

        assertThat(tools.purchase(caller, steps, null, MONEY).toString()).contains("confirms_payment_required", "confirms_payment 를 더해", "모르면 true");
        assertThat(tools.submit(caller, steps, order, null, MONEY).toString()).contains("confirms_payment_required");
        assertThat(tools.purchase(caller, steps, true, MONEY).toString()).contains("submission_required", "submission 으로 제출한다");
        assertThat(tools.submit(caller, steps, order, false, MONEY).toString()).contains("confirms_payment_mismatch");
        assertThat(tools.submit(caller, List.of(PageStep.click("e1"), PageStep.click("e1")), order, true, MONEY).toString()).contains("confirm_alone");
        verify(purchase, never()).delegated(any(), any(), any(), any());
        verify(purchase, never()).submit(any(), any(), any(), any(), any(), any());

        when(purchase.delegated(eq(caller), any(), eq(steps), eq(log))).thenReturn(new PurchaseActOutcome(false, Map.of("status", "done", "done", 1)));
        assertThat(tools.purchase(caller, steps, false, MONEY).toString()).as("주문서만 여는 결제하기").contains("\"done\":1");
        when(purchase.submit(eq(caller), any(), eq(steps), eq(log), any(), any())).thenReturn(new PurchaseActOutcome(false, Map.of("status", "checking_orders")));
        assertThat(tools.submit(caller, steps, order, true, MONEY).toString()).contains("checking_orders");
    }


    @Test
    @DisplayName("승인한 제출 뒤 페이지 안의 확인은 확정한다고 적은 클릭 하나만 받고, 적지 않거나 확정이 아니라고 적거나 제출 조건을 붙이거나 다른 화면이면 결과부터 확인하게 한다")
    void choicePurchaseConfirmsOnPageAfterSubmission() {
        delegatable();
        choice(PAYMENT);
        awaitingPayment();
        when(purchase.awaitingPayment(caller)).thenReturn(true);
        when(purchase.choiceTab(caller)).thenReturn(true);
        when(purchase.stale(any(), any(), any())).thenReturn(true);
        when(purchase.confirmationRead(eq(caller), any(), any(), eq(List.of("e1")))).thenReturn(new ScreenRead("T1", PAYMENT, null));
        when(purchase.confirm(eq(caller), any(), any(), eq(steps), eq(log))).thenReturn(new PurchaseActOutcome(false, Map.of("status", "done", "done", 1)));

        assertThat(tools.purchase(caller, steps, true, MONEY).toString()).as("제출이 연 화면이 아니다").contains("checking_orders");
        when(purchase.confirmScreen(eq(caller), any())).thenReturn(true);
        assertThat(tools.purchase(caller, steps, false, MONEY).toString()).contains("checking_orders");
        assertThat(tools.purchase(caller, steps, null, MONEY).toString()).contains("checking_orders");
        assertThat(tools.submit(caller, steps, ORDER, true, MONEY).toString()).contains("checking_orders");
        assertThat(tools.purchase(caller, List.of(PageStep.click("e1"), PageStep.click("e1")), true, MONEY).toString()).contains("confirm_alone");
        verify(purchase, never()).confirm(any(), any(), any(), any(), any());
        assertThat(tools.purchase(caller, steps, true, MONEY).toString()).contains("\"done\":1");
        verify(purchase, never()).delegated(any(), any(), any(), any());
        when(purchase.confirmationRead(eq(caller), any(), any(), any())).thenReturn(new ScreenRead("T1", PAYMENT, null)
            .with(new PageDialogs(null, List.of(new PageDialog("alert", "결제가 지연되고 있습니다")))));
        assertThat(tools.purchase(caller, steps, true, MONEY).toString()).as("누르기 직전 다시 읽으며 알림창을 닫았다").contains("page_changed", "결제가 지연되고 있습니다");
        when(purchase.confirmationRead(eq(caller), any(), any(), any())).thenReturn(ScreenRead.failed(PageReadStatus.PAGE_CHANGED));
        assertThat(tools.purchase(caller, steps, true, MONEY).toString()).as("비서가 읽은 뒤 화면이 바뀌었다").contains("page_changed");
        verify(purchase, times(1)).confirm(any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("마치지 않은 결제 창에서도 결제를 한 번 더 묻는 확인은 누르고, 확정이 아니라고 적은 일반 누르기는 누르지 않고 본인 정보 도구로 이끈다")
    void confirmsInsideUnfinishedPaymentWindow() {
        delegatable();
        choice(PAYMENT);
        awaitingPayment();
        when(purchase.awaitingPayment(caller)).thenReturn(true);
        when(purchase.confirmScreen(eq(caller), any())).thenReturn(true);
        when(purchase.paymentStep(any(), any())).thenReturn(PaymentStep.IDENTITY);
        when(purchase.confirmationRead(eq(caller), any(), any(), eq(List.of("e1")))).thenReturn(new ScreenRead("T1", PAYMENT, null));
        when(purchase.confirm(eq(caller), any(), any(), eq(steps), eq(log))).thenReturn(new PurchaseActOutcome(false, Map.of("status", "done", "done", 1)));

        assertThat(tools.purchase(caller, steps, true, MONEY).toString()).contains("\"done\":1");
        verify(purchase, times(1)).confirm(any(), any(), any(), any(), any());
        assertThat(tools.act(caller, steps, false, false, false, null, MONEY).toString()).contains("checking_orders", "browser_payment_identity", "필수 약관");
        verify(purchase, times(1)).confirm(any(), any(), any(), any(), any());
        verifyNoInteractions(acts);
    }


    @Test
    @DisplayName("허락 조건을 어기면 카드 없이 실패 결과로 까닭을 돌려준다")
    void refusedActIsError() {
        when(purchase.act(eq(caller), argThat((PageActScreen view) -> "T1".equals(view.tabId())), eq(steps), eq(false), eq(log), eq(false)))
            .thenReturn(Optional.of(new PurchaseActOutcome(true, Map.of("status", "purchase_option", "message", "승인한 옵션이 아니다"))));

        var result = tools.act(caller, "T1", steps, MONEY);

        assertThat(result.get("isError")).isEqualTo(true);
        assertThat(result.toString()).contains("purchase_option");
    }


    @Test
    @DisplayName("구매 탭에서 단추 하나를 넘기면 누를 단계 없이 카드만 띄운다")
    void singleButtonHandoffSkipsAllSteps() {
        when(purchase.act(eq(caller), argThat((PageActScreen view) -> "T1".equals(view.tabId())), eq(List.of()), eq(true), eq(log), eq(false)))
            .thenReturn(Optional.of(new PurchaseActOutcome(false, Map.of("status", "handed_off", "done", 0))));
        when(requests.handOff(user, 31L, "T1")).thenReturn(true);

        assertThat(tools.act(caller, "T1", steps, true, MONEY).toString()).contains("넘기기 카드", "\"done\":0");
        verify(requests).handOff(user, 31L, "T1");
    }


    @ParameterizedTest(name = "카드를 새로 띄움={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("이미 마쳤거나 그만둔 구매라 넘긴 카드를 닫았으면 카드를 띄웠다고 하지 않고 넘기기 거절로 답한다")
    void refusedPaymentHandoffIsNotReportedAsHandedOff(boolean requested) {
        PaymentHandoffs payments = mock(PaymentHandoffs.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<PaymentHandoffs> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(payments);
        when(requests.handOff(user, 31L, "T1")).thenReturn(requested);
        when(payments.humanStep(7L, 31L, "T1", null)).thenReturn(new PaymentHandoffs.HumanStep("주문서를 다시 넘기지 않는다.", null));
        when(caller.originExecution().id()).thenReturn(31L);

        var result = new McpBrowserActPlan(RESOURCES, provider, null, null).purchaseResult(requests, caller, "T1",
            new PurchaseActOutcome(false, Map.of("status", "handed_off", "done", 1)));

        assertThat(result.get("isError")).isEqualTo(true);
        assertThat(result.toString()).contains("payment_handoff_refused", "주문서를 다시 넘기지 않는다.", "앞 단계 1개는 이미 했으니 다시 하지 않는다").doesNotContain("handed_off\"");
    }


    @ParameterizedTest(name = "결제={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("넘기기 카드를 띄우지 못했으면 넘겼다고 답하지 않고 까닭과 다음에 할 일을 담은 실패로 답한다")
    void missingCardIsNotReportedAsHandedOff(boolean payment) {
        PaymentHandoffs payments = mock(PaymentHandoffs.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<PaymentHandoffs> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(payments);
        when(caller.originExecution().id()).thenReturn(31L);
        when(payments.humanStep(7L, 31L, "T1", null)).thenReturn(new PaymentHandoffs.HumanStep(null, null));
        when(requests.handOff(user, 31L, "T1")).thenReturn(false);

        var result = new McpBrowserActPlan(RESOURCES, provider, null, null).handOff(requests, caller, "T1", 1, payment, null, Map.of());

        assertThat(result.get("isError")).isEqualTo(true);
        assertThat(result.toString()).contains("handoff_card_unavailable", "띄우지 못했다", "넘겼다거나 카드를 누르라고 말하지 않는다").doesNotContain("handed_off");
    }


    @ParameterizedTest(name = "결제={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("앞 단계가 있는 넘기기도 거절할 구매면 앞 단계를 하지 않고 거절한다")
    void refusesBeforeRunningEarlierSteps(boolean payment) {
        PaymentHandoffs payments = mock(PaymentHandoffs.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<PaymentHandoffs> provider = mock(ObjectProvider.class);
        BrowserPageActs acts = mock(BrowserPageActs.class);
        when(provider.getObject()).thenReturn(payments);
        when(caller.originExecution().id()).thenReturn(31L);
        when(payments.refusal(7L, 31L, "T1", null)).thenReturn(Optional.of("앞서 넘긴 결제가 있다."));
        when(payments.undeclaredRefusal(7L, 31L, "T1")).thenReturn(Optional.of("앞서 넘긴 결제가 있다."));
        var request = new BrowserActRequest("T1", "screen", "상품", "shop.example.com",
            List.of(new BrowserActRequest.Step(PageStep.click("e1"), "수량 늘리기")), "간편결제", payment, null);

        var result = new McpBrowserActPlan(RESOURCES, provider, null, null).execute(acts, requests, caller, request, null, null, null);

        assertThat(result.toString()).contains("payment_handoff_refused", "앞서 넘긴 결제가 있다.").doesNotContain("이미 했으니");
        verifyNoInteractions(acts);
        verify(requests, never()).handOff(user, 31L, "T1");
    }


    @Test
    @DisplayName("앞서 결제를 넘긴 화면을 결제라고 밝히지 않고 다시 넘기면 카드를 띄우지 않고 까닭을 답한다")
    void refusesUndeclaredHandoffAfterPayment() {
        PaymentHandoffs payments = mock(PaymentHandoffs.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<PaymentHandoffs> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(payments);
        when(caller.originExecution().id()).thenReturn(31L);
        when(payments.undeclaredRefusal(7L, 31L, "T1")).thenReturn(Optional.of("앞서 넘긴 결제가 있다."));

        var result = new McpBrowserActPlan(RESOURCES, provider, null, null).handOff(requests, caller, "T1", 0);

        assertThat(result.toString()).contains("payment_handoff_refused", "앞서 넘긴 결제가 있다.").doesNotContain("handed_off");
        verify(requests, never()).handOff(user, 31L, "T1");
    }


    @Test
    @DisplayName("닫은 결제가 있어 거절할 넘기기는 카드를 띄우지 않고 까닭을 답하고, 다른 주문이라고 밝힌 요약은 카드까지 전달한다")
    void refusesBeforeCardAndPassesDeclaredOrder() {
        PaymentHandoffs payments = mock(PaymentHandoffs.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<PaymentHandoffs> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(payments);
        when(caller.originExecution().id()).thenReturn(31L);
        var cup = new PaymentHandoffs.Order("가게", "컵", List.of(), 1, 5000L);
        var declared = new PaymentHandoffs.Order("가게", "컵", List.of(), 1, 5000L, true);
        when(payments.refusal(7L, 31L, "T1", cup)).thenReturn(Optional.of("닫은 결제가 있다."));
        when(payments.refusal(7L, 31L, "T1", declared)).thenReturn(Optional.empty());
        when(payments.humanStep(7L, 31L, "T1", declared)).thenReturn(new PaymentHandoffs.HumanStep(null, "금액이 4000원에서 5000원으로 바뀌었다."));
        when(requests.handOff(user, 31L, "T1")).thenReturn(true);
        var plan = new McpBrowserActPlan(RESOURCES, provider, null, null);
        var outcome = new PurchaseActOutcome(false, Map.of("status", "handed_off", "done", 1));

        assertThat(plan.purchaseResult(requests, caller, "T1", outcome, cup).toString()).contains("payment_handoff_refused", "닫은 결제가 있다.");
        verify(requests, never()).handOff(user, 31L, "T1");

        var handed = plan.purchaseResult(requests, caller, "T1", outcome, declared);
        assertThat(handed.get("isError")).isEqualTo(false);
        assertThat(handed.toString()).as("처음 주문서와 다른 점도 비서에게 알린다").contains("handed_off", "금액이 4000원에서 5000원으로 바뀌었다.");
        verify(payments).humanStep(7L, 31L, "T1", declared);
    }


    @Test
    @DisplayName("구매 허락이 없으면 일반 화면 조작을 바로 실행하고, 사람이 브라우저를 쥐었으면 하지 않았다고 알린다")
    void noGrantActsDirectlyAndHeldIsReported() {
        when(purchase.act(eq(caller), argThat((PageActScreen view) -> "T1".equals(view.tabId())), eq(steps), eq(false), eq(log), eq(false))).thenReturn(Optional.empty());

        BrowserKey browserKey = caller.browserKey();
        when(acts.act(eq(browserKey), argThat((PageActScreen view) -> "T1".equals(view.tabId())), any(), eq(steps), eq(false), eq(log))).thenReturn(new PageActResult(PageActStatus.DONE, 1));
        assertThat(tools.act(caller, "T1", steps, MONEY).get("isError")).isEqualTo(false);
        verify(acts).act(eq(browserKey), argThat((PageActScreen view) -> "T1".equals(view.tabId())), any(), eq(steps), eq(false), eq(log));

        when(purchase.act(eq(caller), argThat((PageActScreen view) -> "T1".equals(view.tabId())), eq(steps), eq(false), eq(log), eq(false))).thenThrow(new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "held"));
        assertThat(tools.act(caller, "T1", steps, MONEY).toString()).contains("human_held");
    }


    @Test
    @DisplayName("일반 단일 조작에서 다시 찾은 단추의 번호로 조작한다")
    void actUsesCurrentClickRef() {
        var current = List.of(PageStep.click("e3"));
        screenOn("T1", new PageRead(PageReadStatus.OK, "shop.example.test", "", "", false,
            List.of(Map.of("ref", "e3", "kind", "button", "label", "사이즈 펼치기")), false, "S1"));
        when(purchase.clickRef(eq(caller), any(), eq("e1"))).thenReturn(Optional.of(new ObservedClick("e3", true)));
        BrowserKey browserKey = caller.browserKey();
        when(acts.act(eq(browserKey), any(PageActScreen.class), any(), eq(current), eq(false), eq(log))).thenReturn(new PageActResult(PageActStatus.DONE, 1));

        assertThat(tools.act(caller, "T1", steps, MONEY).get("isError")).isEqualTo(false);
        verify(acts).act(eq(browserKey), any(PageActScreen.class), any(), eq(current), eq(false), eq(log));
    }


    @Test
    @DisplayName("마지막 선택으로 맡은 구매 탭의 단일 조작은 다시 찾은 번호로 확인하고, 구매 조작에는 비서가 읽은 번호를 그대로 넘긴다")
    void choiceTabFindsCurrentRef() {
        delegatable();
        screenOn("T1", new PageRead(PageReadStatus.OK, "tickets.example.test", "", "", false,
            List.of(Map.of("ref", "e3", "kind", "link", "label", "인원/좌석 선택", "delegatable", true)), false, "S1"));
        when(purchase.restrictFreeClick(eq(caller), eq("T1"), any())).thenReturn(true);
        when(purchase.choiceTab(caller)).thenReturn(true);
        when(purchase.available(eq(caller), any())).thenReturn(true);
        when(purchase.clickRef(eq(caller), any(), eq("e1"))).thenReturn(Optional.of(new ObservedClick("e3", true)));
        when(purchase.delegated(eq(caller), any(), eq(List.of(PageStep.click("e1"))), any())).thenReturn(new PurchaseActOutcome(false, Map.of("status", "done")));

        assertThat(tools.purchase(caller, List.of(PageStep.click("e1")), false, MONEY).get("isError")).isEqualTo(false);
        verify(purchase, never()).stale(any(), any(), any());
    }


    @Test
    @DisplayName("구매 제한 탭의 클릭과 단일 조작은 현재 번호로 다시 찾지 않고 엄격하게 대조한다")
    void restrictedTabUsesStrictObservation() {
        when(purchase.restrictFreeClick(eq(caller), eq("T1"), any())).thenReturn(true);
        when(purchase.stale(eq(caller), any(), eq(List.of("e1")))).thenReturn(true);

        assertThat(tools.act(caller, "T1", steps, MONEY).toString()).contains("page_changed");
        assertThat(tools.click(caller, "T1", "e1").toString()).contains("page_changed");
        verify(purchase, never()).clickRef(any(), any(), any());
        verifyNoInteractions(acts);
    }


    @Test
    @DisplayName("구매를 맡은 화면에서 누르기를 막으면 브라우저 연결 오류가 아니라 막은 까닭과 조작 도구로 누르는 법을 알리고, 주문 내역 같은 링크에는 구매용 값을 권하지 않는다")
    void tellsWhyClickIsHeldOnPurchasePage() {
        when(purchase.restrictFreeClick(eq(caller), eq("T1"), any())).thenReturn(true);
        clickAsksOwner();

        var result = tools.click(caller, "T1", "e1");

        assertThat(result.get("isError")).isEqualTo(true);
        assertThat(result.toString()).contains("purchase_page", "구매를 맡은 화면이라 이 도구로는 누르지 않았다", "browser_page_act", "이미 있는 정보를 보는 링크와 단추는 purchase 를 주지 않고 누른다")
            .doesNotContain(RESOURCES.text(BrowserToolText.UNAVAILABLE_MESSAGE));
    }


    @Test
    @DisplayName("플러그인이 맡는 사이트는 구매를 맡은 화면이어도 구매 안내가 아니라 그 플러그인의 답을 준다")
    void keepsPluginAnswerOnPurchasePage() {
        when(purchase.restrictFreeClick(eq(caller), eq("T1"), any())).thenReturn(true);
        when(ownedSites.owns(caller)).thenReturn(url -> true);
        when(ownedSites.refusal(eq(caller), any())).thenReturn(Optional.of(Map.of("isError", true, "text", "플러그인으로 읽는다")));
        clickAsksOwner();

        assertThat(tools.click(caller, "T1", "e1").toString()).contains("플러그인으로 읽는다").doesNotContain("purchase_page");
    }


    /** 브라우저의 누르기처럼 화면 주소를 막을지 먼저 묻는다. */
    private void clickAsksOwner() {
        BrowserKey browserKey = caller.browserKey();
        when(acts.click(eq(browserKey), any(PageActScreen.class), eq("e1"), any(), eq(false))).thenAnswer(call -> {
            Predicate<String> owned = call.getArgument(3);
            return new PageClick(owned.test("https://shop.example.test/") ? PageClick.Status.OWNED_SITE : PageClick.Status.CLICKED, "shop.example.test");
        });
    }


    @Test
    @DisplayName("누르기 도구는 다시 찾은 번호로 로그인 화면을 확인한 뒤 그 단추를 누른다")
    void clickUsesCurrentRefForLoginAndClick() {
        screenOn("T1", new PageRead(PageReadStatus.OK, "shop.example.test", "", "", false,
            List.of(Map.of("ref", "e3", "kind", "button", "label", "사이즈 펼치기")), false, "S1"));
        when(purchase.clickRef(eq(caller), any(), eq("e1"))).thenReturn(Optional.of(new ObservedClick("e3", true)));
        BrowserKey browserKey = caller.browserKey();
        when(acts.click(eq(browserKey), any(PageActScreen.class), eq("e3"), any(), eq(false)))
            .thenReturn(new PageClick(PageClick.Status.CLICKED, "shop.example.test"));

        assertThat(tools.click(caller, "T1", "e1").get("isError")).isEqualTo(false);
        var ordered = inOrder(loginGuard, acts);
        ordered.verify(loginGuard).refusal(caller, "T1", List.of("e3"), false);
        ordered.verify(acts).click(eq(browserKey), any(PageActScreen.class), eq("e3"), any(), eq(false));
    }


    @Test
    @DisplayName("앱에 넣을 코드가 보이는 화면은 본인 인증 화면이어도 사람에게 넘기지 않고, 승인 뒤의 확인 단추를 비서가 누른다")
    void clicksConfirmOnCodeScreen() {
        screenOn("T1", new PageRead(PageReadStatus.OK, "card.example.test", "", "", false,
            List.of(Map.of("ref", "e1", "kind", "input", "label", "", "readonly", true, "shown_code", "1234567"), Map.of("ref", "e5", "kind", "button", "label", "확인")),
            false, "S1", "", false, true));
        BrowserKey browserKey = caller.browserKey();
        when(acts.click(eq(browserKey), any(PageActScreen.class), eq("e5"), any(), eq(false)))
            .thenReturn(new PageClick(PageClick.Status.CLICKED, "card.example.test"));

        assertThat(tools.click(caller, "T1", "e5").get("isError")).isEqualTo(false);
        verify(loginGuard).refusal(caller, "T1", List.of("e5"), true);
    }


    @Test
    @DisplayName("사람이 넣은 인증번호가 보이는 화면과 비밀 칸과 묶여 잠긴 단추는 코드 화면으로 보지 않고 본인 인증 넘기기로 보낸다")
    void typedCodeAndLockedButtonStayHuman() {
        Map<String, Object> confirm = Map.of("ref", "e5", "kind", "button", "label", "확인");
        for (var elements : List.of(List.<Map<String, Object>>of(Map.of("ref", "e1", "kind", "input", "label", "인증번호", "shown_code", "123456"), confirm),
            List.<Map<String, Object>>of(Map.of("ref", "e1", "kind", "input", "label", "인증코드", "readonly", true, "shown_code", "123456"),
                Map.of("ref", "e5", "kind", "button", "label", "확인", "effect", "locked")))) {
            screenOn("T1", new PageRead(PageReadStatus.OK, "card.example.test", "", "", false, elements, false, "S1", "", false, true));

            assertThat(tools.click(caller, "T1", "e5").toString()).contains("identity_handoff_required");
        }
        verifyNoInteractions(acts);
    }


    @Test
    @DisplayName("화면이 멈춰 조작이나 누르기를 마치지 못하면 tab_crashed 로 주소를 다시 열라고 안내한다")
    void crashedTabIsReportedForActAndClick() {
        RuntimeException crashed = new IllegalStateException("page act failed",
            new CompletionException(new CdpFailure(CdpFailure.Kind.CRASHED, "Runtime.evaluate")));
        when(purchase.act(eq(caller), argThat((PageActScreen view) -> "T1".equals(view.tabId())), eq(steps), eq(false), eq(log), eq(false))).thenReturn(Optional.empty());
        BrowserKey browserKey = caller.browserKey();
        when(acts.act(eq(browserKey), argThat((PageActScreen view) -> "T1".equals(view.tabId())), any(), eq(steps), eq(false), eq(log))).thenThrow(crashed);
        when(acts.click(eq(browserKey), argThat((PageActScreen view) -> "T1".equals(view.tabId())), eq("e1"), any(), eq(false))).thenThrow(crashed);

        String act = tools.act(caller, "T1", steps, MONEY).toString();
        when(execution.id()).thenReturn(32L);
        String click = tools.click(caller, "T1", "e1").toString();

        assertThat(act).contains("tab_crashed", "browser_page_open", "채우던 값은 저장되지 않고 사라졌다").doesNotContain("act_unavailable");
        assertThat(click).contains("tab_crashed", "browser_page_open", "있었다면 사라졌다").doesNotContain("\"unavailable\"");
    }


    @Test
    @DisplayName("조작하다 브라우저를 잠시 쓸 수 없게 되면 하지 않았다고 하지 않고 어디까지 했는지 화면에서 확인하라고 한다")
    void unavailableBrowserDuringActAsksToCheckScreen() {
        when(purchase.act(eq(caller), any(), eq(steps), eq(false), eq(log), eq(false))).thenThrow(new ApiException(ErrorCode.BROWSER_UNAVAILABLE, "restarting"));

        var result = tools.act(caller, "T1", steps, MONEY);

        assertThat(result.get("isError")).isEqualTo(true);
        assertThat(result.toString()).contains("act_unavailable", "어디까지 했는지");
    }


    /** 앞서 보낸 결제의 결과를 주문 내역으로 확인하는 중으로 둔다. */
    private void awaitingPayment() {
        when(purchase.awaitingResult(caller)).thenReturn(true);
        when(purchase.checkingOrders(eq(caller), any())).thenReturn(Optional.of(new PurchaseActOutcome(true,
            Map.of("status", "checking_orders", "message", RESOURCES.text(BrowserToolText.PURCHASE_CHECKING_MESSAGE)))));
    }


    private static PageDialogs closed(String message) {
        return new PageDialogs(null, List.of(new PageDialog("alert", message)));
    }


    /** 사람이 구매를 맡긴 탭에서 다룰 수 있는 단추를 지금 화면으로 둔다. */
    private void delegatable() {
        when(tabs.withScreenAccess(any(), any())).thenAnswer(call -> call.<Supplier<Object>>getArgument(1).get());
        screenOn("T1", READ);
    }


    /** 마지막 선택으로 맡긴 구매이고 구매용으로 다시 읽어도 같은 화면이다. */
    private void choice(PageRead read) {
        screenOn("T1", read);
        when(purchase.usesChoice(caller)).thenReturn(true);
        when(purchase.assignedRead(eq(caller), any(), any(), any())).thenAnswer(call -> call.getArgument(1));
    }


    /** 서비스가 그 탭을 지금 화면으로 읽은 것으로 둔다. */
    private void screenOn(String tab, PageRead read) {
        BrowserKey browserKey = caller.browserKey();
        when(tabs.read(eq(browserKey), any(), any())).thenReturn(new ScreenRead(tab, read, null));
    }
}
