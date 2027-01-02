package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.bifos.assistant.browser.application.dto.BrowserTabProtection;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.application.port.BrowserKeptTabs;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.payment.application.PaymentContinuations;
import com.bifos.assistant.connector.payment.application.PaymentFlows;
import com.bifos.assistant.connector.payment.application.PaymentJudgeExecutor;
import com.bifos.assistant.connector.payment.application.PaymentScreens;
import com.bifos.assistant.connector.payment.application.PaymentWaitLimits;
import com.bifos.assistant.connector.payment.application.dto.PaymentJudgement;
import com.bifos.assistant.connector.payment.domain.PaymentEntry;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.mcp.payment.application.port.PaymentPopupGrant;
import com.bifos.assistant.mcp.payment.application.port.PaymentPopupGrant.Decision;
import com.bifos.assistant.testsupport.PaymentReports;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;

/**
 * 결제 뒤 팝업 정리와 내역 대조를 가짜 화면에서 확인한다.
 */
class PaymentWrapUpTest extends ProductOfferTestBase {
    private static final PaymentJudgement ACTIVE = PaymentJudgement.of(PaymentJudgement.Screen.ACTIVE);
    private static final PaymentJudgement COMPLETED = new PaymentJudgement(PaymentJudgement.Screen.COMPLETED, true, 15900L, 2);
    private static final PaymentJudgement UNREADABLE = PaymentJudgement.of(PaymentJudgement.Screen.UNREADABLE);

    @Autowired
    AgentExecutionRepository executionRows;
    @Autowired
    PaymentFlows flows;
    @Autowired
    PaymentWaitLimits limits;
    @Autowired
    PaymentFlowCodec codec;
    @Autowired
    PaymentJudgeExecutor judges;
    @Autowired
    PaymentScreens paymentScreens;
    @Autowired
    PaymentContinuations continuations;
    @Autowired
    PaymentPopupGrant popups;
    @Autowired
    PaymentHandoffs paymentHandoffs;
    @Autowired
    BrowserKeptTabs keptTabs;


    @BeforeEach
    void runInline() {
        doAnswer(invocation -> {
            ((Runnable)invocation.getArgument(0)).run();
            return true;
        }).when(judges).submit(any());
        doNothing().when(continuations).request(any(), any());
        doNothing().when(continuations).wrapUp(any());
    }


    @Test
    @DisplayName("이전 승인으로 인증을 마쳐도 비서가 확정 권한을 쓰지 않고 팝업 정리만 한 번 요청한다")
    void skipsConfirmationAfterAuthentication() throws Exception {
        var waiting = wrapping();
        assertThat(contents.findById(waiting.id()).orElseThrow().confirmClaimedAt()).isNull();
        verify(continuations).wrapUp(waiting.paymentRootId());
    }


    @Test
    @DisplayName("사람이 결제한 주문서는 완료 화면만으로 닫지 않고 같은 대화의 주문 내역을 대조한다")
    void requiresOrderHistoryAfterManualPayment() throws Exception {
        Long origin = jdbc.queryForObject("select id from agent_execution where hermes_session_id = ? order by id limit 1", Long.class, session);
        paymentHandoffs.open(user.id(), origin, "TAB7", PaymentHandoffs.Stage.ORDER_SHEET,
            new PaymentHandoffs.Order("가게", "두유", List.of("빨강"), 2, 15900L));
        ConnectorAction handoff = actions.findAll().stream().filter(row -> row.handoff() != null && "TAB7".equals(row.handoff().tab()))
            .findFirst().orElseThrow();
        doReturn(COMPLETED).when(paymentScreens).judge(any(), any(), any(), any(), any());

        handoffButtons.close(user, conversationId(), handoff.publicId(), HandoffCloseOutcome.DONE);

        var checking = flowOf(handoff);
        assertThat(checking.phase()).isEqualTo(PaymentPhase.LOOKUP);
        var line = new PaymentHandoffs.Line("두유", 15900L, 2, checking.orderSince(), null, "ORDERS", "주문접수");
        judgeOrdersAs("FOUND");
        paymentHandoffs.report(user.id(), origin, checking.lookup().lookupId(), PaymentReports.handed(true, List.of(line)));
        assertThat(flowOf(handoff).phase()).isEqualTo(PaymentPhase.DONE);
    }


    @Test
    @DisplayName("승인 카드가 없는 주문서 넘기기는 결제했어요 뒤 결제 중이어도 확정 단추를 보지 않고 팝업 정리로 간다")
    void orderSheetNeverConfirms() throws Exception {
        Long origin = jdbc.queryForObject("select id from agent_execution where hermes_session_id = ? order by id limit 1", Long.class, session);
        var opened = paymentHandoffs.open(user.id(), origin, "TAB7", PaymentHandoffs.Stage.ORDER_SHEET,
            new PaymentHandoffs.Order("가게", "두유", List.of("빨강"), 2, 18900L));
        assertThat(opened.opened()).isTrue();
        ConnectorAction handoff = actions.findAll().stream().filter(row -> row.handoff() != null && "TAB7".equals(row.handoff().tab()))
            .findFirst().orElseThrow();
        doReturn(ACTIVE).when(paymentScreens).judge(any(), any(), any(), any(), any());

        handoffButtons.close(user, conversationId(), handoff.publicId(), HandoffCloseOutcome.DONE);

        assertThat(flowOf(handoff).phase()).isEqualTo(PaymentPhase.WRAPPING);
        verify(continuations).wrapUp(handoff.paymentRootId());
    }


    @Test
    @DisplayName("정리 중인 넘긴 탭에서는 판단이 고른 거절 단추와 같은 요소만 카드 없이 받고, 한 정리에서 세 번까지다")
    void allowsOnlyJudgedDeclineButtonUpToThree() throws Exception {
        var waiting = wrapping();
        String tab = reload(waiting).handoff().tab();
        PageRead popup = popupPage();
        doReturn(Optional.of("e2")).when(paymentScreens).declineTarget(any(), any(), any());

        assertThat(popups.decide(origin(), tab, popup, List.of(PageStep.click("e2")))).isEqualTo(Decision.ALLOW);
        assertThat(popups.decide(origin(), tab, popup, List.of(PageStep.click("e3")))).as("가입하기는 판단이 고른 단추가 아니다")
            .isEqualTo(Decision.REFUSE);
        assertThat(popups.decide(origin(), tab, popup, List.of(PageStep.click("e4")))).as("사람 몫 요소는 받지 않는다")
            .isEqualTo(Decision.REFUSE);
        assertThat(popups.decide(origin(), tab, popup, List.of(PageStep.click("e2"), PageStep.click("e2")))).as("클릭 하나만 받는다")
            .isEqualTo(Decision.REFUSE);
        assertThat(popups.decide(origin(), tab, popup, List.of(PageStep.click("e2")))).isEqualTo(Decision.ALLOW);
        assertThat(popups.decide(origin(), tab, popup, List.of(PageStep.click("e2")))).isEqualTo(Decision.ALLOW);
        assertThat(popups.decide(origin(), tab, popup, List.of(PageStep.click("e2")))).as("네 번째는 거절한다").isEqualTo(Decision.REFUSE);
        assertThat(flowOf(waiting).wrapClicks()).isEqualTo(3);
    }


    @Test
    @DisplayName("판단이 거절 단추를 고르지 못하면 거절하고, 넘긴 탭이 아니거나 정리 중이 아니면 구매 탭 허락으로 넘긴다")
    void refusesWithoutJudgedButtonAndIgnoresOtherTabs() throws Exception {
        var waiting = wrapping();
        String tab = reload(waiting).handoff().tab();
        PageRead popup = popupPage();
        doReturn(Optional.empty()).when(paymentScreens).declineTarget(any(), any(), any());

        assertThat(popups.decide(origin(), tab, popup, List.of(PageStep.click("e2")))).isEqualTo(Decision.REFUSE);
        assertThat(popups.decide(origin(), tab + "X", popup, List.of(PageStep.click("e2")))).isEqualTo(Decision.NONE);

        doReturn(UNREADABLE).when(paymentScreens).judge(any(), any(), any(), any(), any());
        endWrapTurn();
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(popups.decide(origin(), tab, popup, List.of(PageStep.click("e2")))).as("정리 중이 아니다").isEqualTo(Decision.NONE);
    }


    @Test
    @DisplayName("정리를 이어 간 turn 이 끝나면 화면을 다시 판단해 완료 화면이면 완료로 닫는다")
    void closesDoneWhenWrapTurnEndsOnCompletedScreen() throws Exception {
        var waiting = wrapping();
        doReturn(COMPLETED).when(paymentScreens).judge(any(), any(), any(), any(), any());

        endWrapTurn();

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.DONE);
        assertThat(reload(waiting).status()).isEqualTo(ActionStatus.SUCCEEDED);
    }


    @Test
    @DisplayName("정리를 시작하기 전에 시작한 turn 이 끝난 것으로는 다시 판단하지 않는다")
    void ignoresTurnStartedBeforeWrapping() throws Exception {
        var waiting = wrapping();
        doReturn(COMPLETED).when(paymentScreens).judge(any(), any(), any(), any(), any());
        jdbc.update("update agent_execution set status = 'SUCCEEDED', started_at = ? where conversation_id = ?",
            Timestamp.from(now.minusSeconds(60)), conversationId());

        flows.wrapTurnEnded(conversationId());

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.WRAPPING);
    }


    @Test
    @DisplayName("정리 뒤 화면 판단을 적으려고 기다리는 사이 시간 제한이 묶음을 먼저 닫으면, 옛 상태로 내역 읽기를 다시 시작하지 않는다")
    void closedWhileWrapJudgementWaitsStaysClosed() throws Exception {
        var waiting = wrapping();
        doReturn(UNREADABLE).when(paymentScreens).judge(any(), any(), any(), any(), any());

        PaymentLockRace.commitWhileWaiting(jdbc, manager, waiting.paymentRootId(),
            () -> limits.closeOverdue(now.plus(Duration.ofDays(1))), this::endWrapTurn);

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        verify(continuations, never()).request(any(), any());
    }


    /** 결제 승인 뒤 본인 확인을 요구받아 인증 넘기기 묶음이 생긴 상태로 만든다. */
    private ConnectorAction authenticationHanded() throws Exception {
        var ready = prepareFinalPurchase();
        waitForPaymentAuthentication();
        var waiting = approveAndWait(ready);
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.HANDED);
        return waiting;
    }


    @Test
    @DisplayName("결제 뒤 정리 중에는 승인 줄이 인증 기다림이어도 그 범위의 넘긴 탭을 읽고 조작하게 하고, 넘김 중이거나 범위 밖, 탭 닫기에는 그대로 지킨다")
    void wrappingTabIsUsableOnlyInItsScope() throws Exception {
        var waiting = authenticationHanded();
        String tab = reload(waiting).handoff().tab();
        PaymentFlow.Scope scope = flowOf(waiting).scope();
        var own = new BrowserTabScope(scope.conversationId(), scope.subtaskId());
        var since = now.minus(Duration.ofHours(1));
        assertThat(keptTabs.protection(user.id(), tab, since, own)).as("사람에게 넘긴 동안은 지킨다").isEqualTo(BrowserTabProtection.KEPT);

        doReturn(ACTIVE).when(paymentScreens).judge(any(), any(), any(), any(), any());
        handoffButtons.close(user, conversationId(), waiting.publicId(), HandoffCloseOutcome.DONE);
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.WRAPPING);
        assertThat(reload(waiting).status()).as("정리 중에도 승인 줄은 인증 기다림이다").isEqualTo(ActionStatus.WAITING);

        assertThat(keptTabs.protection(user.id(), tab, since, own)).isEqualTo(BrowserTabProtection.PURCHASE);
        assertThat(keptTabs.keptTabs(user.id(), since, own)).as("팝업 정리가 그 탭을 읽는다").doesNotContain(tab);
        var other = new BrowserTabScope(scope.conversationId() + 1000, null);
        assertThat(keptTabs.protection(user.id(), tab, since, other)).as("다른 대화는 그 탭을 쓰지 못한다").isEqualTo(BrowserTabProtection.KEPT);
        assertThat(keptTabs.keptTabs(user.id(), since, other)).contains(tab);
        assertThat(keptTabs.kept(user.id(), tab, since)).as("탭 닫기는 그 탭을 닫지 않는다").isTrue();
    }


    @ParameterizedTest(name = "카드 뒤에 새 글이 있음: {0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("인증을 마쳐 확정 단추가 남은 화면에서 서버가 카드를 마치면, 새 글이 있든 없든 확정 단추를 누르지 않고 내역만 읽는다")
    void giveBackNeverConfirms(boolean newMessage) throws Exception {
        var waiting = authenticationHanded();
        doReturn(ACTIVE).when(paymentScreens).judge(any(), any(), any(), any(), any());
        if (newMessage) {
            sayAfter(waiting);
        }

        assertThat(handoffButtons.closeByServer(user, reload(waiting)).result()).isEqualTo(HandoffCloseResult.CHECKING);

        assertOnlyLooksUp(waiting);
    }


    @ParameterizedTest(name = "카드 뒤에 새 글이 있음: {0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("직접 결제하던 주문서에서 서버가 카드를 마치면 그만둔 것으로 끝내지 않고 주문 내역을 읽는다")
    void giveBackOfOrderSheetLooksUp(boolean newMessage) {
        Long origin = jdbc.queryForObject("select id from agent_execution where hermes_session_id = ? order by id limit 1", Long.class, session);
        paymentHandoffs.open(user.id(), origin, "TAB7", PaymentHandoffs.Stage.ORDER_SHEET,
            new PaymentHandoffs.Order("가게", "두유", List.of("빨강"), 2, 15900L));
        ConnectorAction handoff = actions.findAll().stream().filter(row -> row.handoff() != null && "TAB7".equals(row.handoff().tab()))
            .findFirst().orElseThrow();
        doReturn(ACTIVE).when(paymentScreens).judge(any(), any(), any(), any(), any());
        if (newMessage) {
            sayAfter(handoff);
        }

        assertThat(handoffButtons.closeByServer(user, reload(handoff)).result()).isEqualTo(HandoffCloseResult.CHECKING);

        assertOnlyLooksUp(handoff);
    }


    /** 카드가 뜬 뒤 사람이 그 대화에 글을 보냈다. */
    private void sayAfter(ConnectorAction card) {
        messages.save(ChatMessage.fromUser(conversationId(), user.id(), "역시 안 살래", reload(card).handoff().at().plusSeconds(1)));
    }


    /** 사람의 응답을 남기고 내역 읽기로만 갔는지 본다. */
    private void assertOnlyLooksUp(ConnectorAction card) {
        assertThat(flowOf(card).phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(flowOf(card).lookup().entry()).isEqualTo(PaymentEntry.FINISH);
        assertThat(reload(card).handoff().outcome()).isEqualTo(HandoffOutcome.DONE);
    }


    @Test
    @DisplayName("사람이 마쳤다고 한 주문서의 정리 중인 탭은 닫힌 넘기기여도 그 범위에서 조작할 수 있어 허락한 닫기를 누르고, 다른 범위에는 열어 주지 않는다")
    void wrappingOrderSheetTabCanBeOperated() throws Exception {
        orderSheetWrapping(PaymentHandoffs.Stage.ORDER_SHEET);
        var since = now.minus(Duration.ofHours(1));

        assertThat(keptTabs.protection(user.id(), "TAB7", since, new BrowserTabScope(conversationId(), null)))
            .as("보호가 없다고 보면 조작 직전에 모르는 탭으로 멈춘다").isEqualTo(BrowserTabProtection.PURCHASE);
        assertThat(keptTabs.protection(user.id(), "TAB7", since, new BrowserTabScope(conversationId() + 1000, null))).isEqualTo(BrowserTabProtection.FREE);
        assertThat(keptTabs.protection(user.id(), "TAB8", since, new BrowserTabScope(conversationId(), null))).isEqualTo(BrowserTabProtection.FREE);
    }


    @Test
    @DisplayName("주문서를 직접 결제한 뒤 팝업을 닫아 달라고 새 말로 부탁해도, 넘긴 화면을 떠나지 않았으면 거절 단추만 받는다")
    void nextMessageOnHandedScreenStaysGuarded() throws Exception {
        linkPurchaseQuestion(session, true);
        orderSheetWrapping(PaymentHandoffs.Stage.ORDER_SHEET);
        doReturn(Optional.empty()).when(paymentScreens).declineTarget(any(), any(), any());
        var steps = List.of(PageStep.click("e2"));
        assertThat(popups.decide(origin(), "TAB7", popupPage(), steps)).as("같은 요청").isEqualTo(Decision.REFUSE);

        assertThat(popups.decide(asking(null), "TAB7", popupPage(), steps)).as("어느 요청인지 모르면 지킨다").isEqualTo(Decision.REFUSE);
        assertThat(popups.decide(asking(-1L), "TAB7", popupPage(), steps)).as("다음 말").isEqualTo(Decision.REFUSE);
    }


    @Test
    @DisplayName("비서가 그 탭에 다른 주소를 열어 넘긴 화면을 떠났으면 새 요청의 조작을 옛 주문서 정리 기록이 막지 않고, 같은 요청이거나 같은 주소를 다시 열었으면 그대로 거절 단추만 받는다")
    void newRequestAfterLeavingHandedScreenIsNotHeld() throws Exception {
        linkPurchaseQuestion(session, true);
        orderSheetWrapping(PaymentHandoffs.Stage.ORDER_SHEET);
        doReturn(Optional.empty()).when(paymentScreens).declineTarget(any(), any(), any());
        var steps = List.of(PageStep.click("e2"));
        String handed = "https://shop.example/order/1";
        popups.opened(asking(-1L), "TAB8", handed, "https://shop.example/", "https://shop.example/");
        assertThat(popups.decide(asking(-1L), "TAB7", popupPage(), steps)).as("다른 탭을 열었다").isEqualTo(Decision.REFUSE);

        popups.opened(asking(-1L), "TAB7", handed, handed + "#pay", handed + "#pay");
        assertThat(popups.decide(asking(-1L), "TAB7", popupPage(), steps)).as("같은 주소를 다시 열었다").isEqualTo(Decision.REFUSE);
        popups.opened(asking(-1L), "TAB7", null, "https://shop.example/", "https://shop.example/");
        assertThat(popups.decide(asking(-1L), "TAB7", popupPage(), steps)).as("떠난 주소를 모른다").isEqualTo(Decision.REFUSE);

        popups.opened(asking(-1L), "TAB7", handed, "https://shop.example/", "https://shop.example/");

        assertThat(popups.decide(asking(-1L), "TAB7", popupPage(), steps)).as("새 요청").isEqualTo(Decision.NONE);
        assertThat(popups.decide(origin(), "TAB7", popupPage(), steps)).as("같은 요청").isEqualTo(Decision.REFUSE);

        popups.opened(asking(-1L), "TAB7", "https://shop.example/", handed, handed);
        assertThat(popups.decide(asking(-1L), "TAB7", popupPage(), steps)).as("넘긴 주소로 돌아왔다").isEqualTo(Decision.REFUSE);
    }


    @Test
    @DisplayName("승인한 결제의 인증이나 직접 결제 뒤의 인증을 정리하는 탭은 새 요청이 와도 거절 단추만 받는다")
    void newRequestKeepsSubmittedPaymentGuarded() throws Exception {
        var waiting = wrapping();
        doReturn(Optional.empty()).when(paymentScreens).declineTarget(any(), any(), any());
        assertThat(popups.decide(asking(-1L), reload(waiting).handoff().tab(), popupPage(), List.of(PageStep.click("e2")))).isEqualTo(Decision.REFUSE);
    }


    @Test
    @DisplayName("주문서를 직접 결제한 뒤 남은 인증까지 마쳤다고 한 탭은 새 요청이 와도 거절 단추만 받는다")
    void newRequestKeepsVerifiedOrderSheetGuarded() throws Exception {
        linkPurchaseQuestion(session, true);
        orderSheetWrapping(PaymentHandoffs.Stage.VERIFY);
        doReturn(Optional.empty()).when(paymentScreens).declineTarget(any(), any(), any());
        assertThat(popups.decide(asking(-1L), "TAB7", popupPage(), List.of(PageStep.click("e2")))).isEqualTo(Decision.REFUSE);
    }


    /** 화면을 넘기고 사람이 마쳤다고 했지만 완료 화면이 아니라 정리 중인 주문서 묶음을 만든다. */
    private void orderSheetWrapping(PaymentHandoffs.Stage stage) {
        paymentHandoffs.open(user.id(), origin().id(), "TAB7", stage, null);
        ConnectorAction handoff = actions.findAll().stream().filter(row -> row.handoff() != null && "TAB7".equals(row.handoff().tab()))
            .findFirst().orElseThrow();
        doReturn(ACTIVE).when(paymentScreens).judge(any(), any(), any(), any(), any());
        handoffButtons.close(user, conversationId(), handoff.publicId(), HandoffCloseOutcome.DONE);
        assertThat(flowOf(handoff).phase()).isEqualTo(PaymentPhase.WRAPPING);
    }


    /** 화면을 넘긴 실행이다. */
    private AgentExecution origin() {
        return executionRows.findById(jdbc.queryForObject("select id from agent_execution where hermes_session_id = ? order by id limit 1", Long.class, session))
            .orElseThrow();
    }


    /** 같은 대화에서 다른 사용자 질문으로 시작한 실행이다. */
    private AgentExecution asking(Long question) {
        AgentExecution next = mock(AgentExecution.class);
        when(next.id()).thenReturn(-1L);
        when(next.treeRootId()).thenReturn(-1L);
        when(next.userId()).thenReturn(user.id());
        when(next.conversationId()).thenReturn(conversationId());
        when(next.questionMessageId()).thenReturn(question);
        return next;
    }


    /** 끝냈어요 뒤 결제 중인 화면에 확정 단추가 없어 팝업 정리 중인 묶음을 만든다. */
    private ConnectorAction wrapping() throws Exception {
        var waiting = authenticationHanded();
        doReturn(ACTIVE).when(paymentScreens).judge(any(), any(), any(), any(), any());
        handoffButtons.close(user, conversationId(), waiting.publicId(), HandoffCloseOutcome.DONE);
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.WRAPPING);
        return waiting;
    }


    /** 정리를 이어 간 turn 이 정리를 시작한 뒤 돌고 끝났다. */
    private void endWrapTurn() {
        jdbc.update("update agent_execution set status = 'SUCCEEDED', started_at = ? where conversation_id = ?",
            Timestamp.from(now.plusSeconds(5)), conversationId());
        flows.wrapTurnEnded(conversationId());
    }


    /** 닫기 e2, 가입하기 e3, 사람 몫 결제 단추 e4 가 있는 가짜 팝업 화면이다. */
    private static PageRead popupPage() {
        return new PageRead(PageReadStatus.OK, "pay.example", "주문 완료", "멤버십에 가입하세요", false, List.of(
            Map.of("ref", "e2", "kind", "button", "label", "다음에 할게요"),
            Map.of("ref", "e3", "kind", "button", "label", "가입하기"),
            Map.of("ref", "e4", "kind", "button", "label", "결제하기", "human_only", true, "reason", "payment")), false, "POPUPDOC");
    }


    private PaymentFlow flowOf(ConnectorAction row) {
        return codec.open(actions.findById(reload(row).paymentRootId()).orElseThrow()).orElseThrow();
    }


    private ConnectorAction reload(ConnectorAction action) {
        return actions.findByPublicId(action.publicId()).orElseThrow();
    }
}
