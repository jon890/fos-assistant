package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.approval.application.port.PaymentFlowHooks;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.payment.application.PaymentContinuations;
import com.bifos.assistant.connector.payment.application.PaymentFlows;
import com.bifos.assistant.connector.payment.application.PaymentJudgeExecutor;
import com.bifos.assistant.connector.payment.application.PaymentScreens;
import com.bifos.assistant.connector.payment.application.dto.PaymentJudgement;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.testsupport.PaymentReports;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 결과를 모르거나 다시 누를 수 없는 인증 묶음이 새 승인 카드로 가는 길(스펙 REQ2, REQ8 의 재승인)과 대화의 "다시 찾기" 를 공개 진입점으로 돌려 본다. 화면 판단은
 * 대역이고, 결제는 대역 실행기에만 보낸다.
 */
class PaymentReapprovalTest extends ProductOfferTestBase {
    /** 대역 주문서와 승인값의 상품 번호다. 새 카드의 주문서가 이 상품이면 같은 상품이다. */
    private static final String PRODUCT = "1234567";

    @Autowired
    BrowserScreens browserScreens;
    @Autowired
    PaymentFlows flows;
    @Autowired
    PaymentFlowCodec codec;
    @Autowired
    PaymentJudgeExecutor judges;
    @Autowired
    PaymentScreens paymentScreens;
    @Autowired
    PaymentContinuations continuations;
    @Autowired
    PlatformTransactionManager transactionManager;


    @BeforeEach
    void runInline() {
        doAnswer(invocation -> {
            ((Runnable)invocation.getArgument(0)).run();
            return true;
        }).when(judges).submit(any());
        doNothing().when(continuations).request(any(), any());
    }


    @Test
    @DisplayName("넘긴 지 30분이 지나 열어 만료이고 내역에 없으면 다시 누르지 않고 새 승인을 기다리며, 붙은 카드의 승인 결제가 끝나면 그 결과로 완료로 닫는다")
    void reapprovesAfterThirtyMinutesAndClosesDoneWithNewCard() throws Exception {
        var waiting = reapproving();
        assertThat(flowOf(waiting).reapprovalCard()).isFalse();
        assertThat(flowOf(waiting).retried()).as("다시 누르기를 쓰지 않았다").isFalse();
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
        Instant expiry = now.plus(Duration.ofMinutes(40));
        assertThat(attach(PRODUCT, expiry)).contains(waiting.paymentRootId());
        assertThat(root(waiting).paymentWaitSince()).as("기다림 시각이 카드 만료 시각으로 바뀐다").isAfter(expiry.minusSeconds(1));

        ConnectorAction approval = approveAttachedCard(waiting, "SUCCEEDED", null);
        inTransaction(() -> flows.reapprovalEnded(waiting.paymentRootId(), PaymentFlowHooks.EndReason.SETTLED));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.DONE);
        assertThat(flowOf(waiting).attemptActionId()).isEqualTo(approval.id());
    }


    @Test
    @DisplayName("새 승인 카드가 붙은 뒤 사람이 앞 결제 화면을 열어도, 기다림 시각은 새 카드의 만료 시각으로 남는다")
    void keepsCardExpiryWhenViewedAfterAttach() throws Exception {
        var waiting = reapproving();
        assertThat(attach(PRODUCT, now.plus(Duration.ofMinutes(40)))).isPresent();
        Instant expiry = root(waiting).paymentWaitSince();
        assertThat(actions.findById(waiting.id()).orElseThrow().handoff().closedAt()).as("앞 결제 카드는 열려 있다").isNull();

        try (var screen = CardScreen.open(browserScreens, user.id(), waiting.publicId())) {
            assertThat(root(waiting).paymentWaitSince()).isEqualTo(expiry);
        }
    }


    @Test
    @DisplayName("붙은 카드의 승인 결제가 금액이 바뀌어 실패하면 다시 연 카드를 기다리고, 카드가 끝나면 그만둠으로 닫는다")
    void amountChangedWaitsForReopenedCardThenStops() throws Exception {
        var waiting = reapproving();
        assertThat(attach(PRODUCT, now.plus(Duration.ofMinutes(40)))).isPresent();
        approveAttachedCard(waiting, "FAILED", "purchase_amount_changed");

        inTransaction(() -> flows.reapprovalEnded(waiting.paymentRootId(), PaymentFlowHooks.EndReason.SETTLED));
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.REAPPROVING);

        inTransaction(() -> flows.reapprovalEnded(waiting.paymentRootId(), PaymentFlowHooks.EndReason.FINAL));
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.STOPPED);
    }


    @Test
    @DisplayName("붙은 카드의 승인 결제가 결과 모름으로 끝나면 묶음도 결과 모름으로 닫고, 결제 중이면 닫지 않는다")
    void attachedCardFollowsUnknownAndWaitsWhileExecuting() throws Exception {
        var waiting = reapproving();
        assertThat(attach(PRODUCT, now.plus(Duration.ofMinutes(40)))).isPresent();
        approveAttachedCard(waiting, "EXECUTING", null);

        inTransaction(() -> flows.reapprovalEnded(waiting.paymentRootId(), PaymentFlowHooks.EndReason.FINAL));
        assertThat(flowOf(waiting).phase()).as("결제 중이면 그 끝을 기다린다").isEqualTo(PaymentPhase.REAPPROVING);

        jdbc.update("update connector_action set status = 'UNKNOWN' where id = ?", waiting.id());
        inTransaction(() -> flows.reapprovalEnded(waiting.paymentRootId(), PaymentFlowHooks.EndReason.SETTLED));
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
    }


    @Test
    @DisplayName("새 승인을 기다리는 묶음에 다른 상품의 카드는 붙지 않고, 카드가 붙은 뒤에는 두 번째 카드가 붙지 않는다")
    void attachesOnlySameProductAndOnlyOnce() throws Exception {
        var waiting = reapproving();
        Instant expiry = now.plus(Duration.ofMinutes(40));

        assertThat(attach("다른 상품", expiry)).isEmpty();
        assertThat(flowOf(waiting).reapprovalCard()).isFalse();

        assertThat(attach(PRODUCT, expiry)).contains(waiting.paymentRootId());
        assertThat(flowOf(waiting).reapprovalCard()).isTrue();
        assertThat(attach(PRODUCT, expiry)).as("한 묶음에 두 번째 카드는 붙지 않는다").isEmpty();
    }


    @Test
    @DisplayName("카드가 붙은 묶음은 승인 줄 없이 카드를 그만두거나 카드가 만료되면 그만둠으로 닫히고, 결과를 기다리는 닫기로는 닫히지 않는다")
    void attachedCardWithoutApprovalStopsOnlyOnFinal() throws Exception {
        var waiting = reapproving();
        assertThat(attach(PRODUCT, now.plus(Duration.ofMinutes(40)))).isPresent();

        inTransaction(() -> flows.reapprovalEnded(waiting.paymentRootId(), PaymentFlowHooks.EndReason.SETTLED));
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.REAPPROVING);

        inTransaction(() -> flows.reapprovalEnded(waiting.paymentRootId(), PaymentFlowHooks.EndReason.FINAL));
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.STOPPED);
    }


    @Test
    @DisplayName("결과 모름으로 닫힌 인증 묶음에서 대화의 다시 찾기가 내역 없음이면 다시 누르지 않고 새 승인을 기다린다")
    void searchAgainReapprovesWhenNone() throws Exception {
        var waiting = unknownAfterFinish();

        flows.report(user.id(), conversationId(), null, null, PaymentReports.read(true, List.of()));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.REAPPROVING);
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("결과 모름으로 닫힌 인증 묶음에서 대화의 다시 찾기가 그 주문을 찾으면 완료로 닫는다")
    void searchAgainClosesDoneWhenFound() throws Exception {
        var waiting = unknownAfterFinish();

        judgeOrdersAs("FOUND");
        flows.report(user.id(), conversationId(), null, null, PaymentReports.read(true, List.of(paidLine(now))));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.DONE);
    }


    @Test
    @DisplayName("다시 찾기의 내역이 애매하면 결과 모름에 그대로 두고 새 승인을 띄우지 않는다")
    void searchAgainKeepsUnknownWhenAmbiguous() throws Exception {
        var waiting = unknownAfterFinish();

        String reply = flows.report(user.id(), conversationId(), null, null, PaymentReports.read(false, List.of()));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(reply).contains("다시 누르지 말고");
    }


    @Test
    @DisplayName("결과 모름 묶음 뒤에 같은 대화와 대화 밖에서 끝난 결제가 스무 건 넘게 쌓여도 다시 찾기가 그 묶음을 찾는다")
    void searchAgainFindsRootBehindManyFinishedRoots() throws Exception {
        var waiting = unknownAfterFinish();
        for (int i = 0; i < 25; i++) {
            finishedCopyOf(waiting, i % 2 == 0 ? conversationId() : null);
        }

        judgeOrdersAs("FOUND");
        flows.report(user.id(), conversationId(), null, null, PaymentReports.read(true, List.of(paidLine(now))));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.DONE);
    }


    /** 그 묶음 첫 줄을 복제해 완료로 닫힌 새 묶음을 만든다. 실제 결제를 거치지 않고 묶음 수만 늘린다. */
    private void finishedCopyOf(ConnectorAction approval, Long conversation) {
        List<String> columns = jdbc.queryForList("""
            select column_name from information_schema.columns
             where lower(table_name) = 'connector_action' and lower(column_name) not in ('id', 'public_id', 'dedupe_key', 'conversation_id')
            """, String.class);
        String list = String.join(", ", columns);
        jdbc.update("insert into connector_action (public_id, dedupe_key, conversation_id, " + list + ") select ?, ?, ?, " + list
            + " from connector_action where id = ?", UUID.randomUUID(), "copy-" + UUID.randomUUID(), conversation, approval.paymentRootId());
        Long copy = jdbc.queryForObject("select max(id) from connector_action", Long.class);
        jdbc.update("update connector_action set payment_root_id = id where id = ?", copy);
        inTransaction(() -> {
            ConnectorAction row = actions.findById(copy).orElseThrow();
            codec.seal(row, codec.open(root(approval)).orElseThrow().withPhase(PaymentPhase.DONE), null);
            actions.save(row);
        });
    }


    /** 결제 승인 뒤 본인 확인을 요구받아 인증 넘기기 묶음이 생긴 상태로 만든다. */
    private ConnectorAction authenticationHanded() throws Exception {
        var ready = prepareFinalPurchase();
        waitForPaymentAuthentication();
        var waiting = approveAndWait(ready);
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.HANDED);
        return waiting;
    }


    /** 30분 뒤 열어 만료, 내역 없음으로 새 승인을 기다리는 묶음을 만든다. */
    private ConnectorAction reapproving() throws Exception {
        var waiting = authenticationHanded();
        handedThirtyOneMinutesAgo(waiting);
        openExpiredAndFindNothing(waiting);
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.REAPPROVING);
        return waiting;
    }


    /** 인증을 마쳤어요 뒤 화면을 읽지 못하고 내역에도 없어 결과 모름으로 닫힌 묶음을 만든다. */
    private ConnectorAction unknownAfterFinish() throws Exception {
        return finishWithoutOrder(authenticationHanded());
    }


    private ConnectorAction finishWithoutOrder(ConnectorAction waiting) {
        doReturn(PaymentJudgement.of(PaymentJudgement.Screen.UNREADABLE)).when(paymentScreens).judge(any(), any(), any(), any(), any());
        handoffButtons.close(user, conversationId(), waiting.publicId(), HandoffCloseOutcome.DONE);
        flows.report(user.id(), conversationId(), null, flowOf(waiting).lookup().lookupId(), PaymentReports.read(true, List.of()));
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        return waiting;
    }


    /** 인증 넘기기를 31분 전에 넘긴 것으로 바꾼다. 다시 누르기 30분은 넘긴 때부터 센다. 시계를 옮기면 카드 고름의 30분도 지나 새 카드를 준비하지 못한다. */
    private void handedThirtyOneMinutesAgo(ConnectorAction waiting) {
        jdbc.update("update connector_action set handoff_at = ? where id = ?", Timestamp.from(now.minus(Duration.ofMinutes(31))), waiting.id());
    }


    private void openExpiredAndFindNothing(ConnectorAction waiting) {
        doReturn(PaymentJudgement.of(PaymentJudgement.Screen.EXPIRED)).when(paymentScreens).judge(any(), any(), any(), any(), any());
        flows.view(user.id(), conversationId(), waiting.publicId(), true);
        var lookup = flowOf(waiting);
        assertThat(lookup.phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(lookup.lookup().withinResubmit()).isFalse();
        flows.report(user.id(), conversationId(), null, lookup.lookup().lookupId(), PaymentReports.read(true, List.of()));
    }


    /**
     * 붙은 카드를 승인해 승인 줄이 묶음의 지금 시도가 된 상태로 만든다. 같은 대화에서 승인 카드를 두 번 준비하는 도우미가 없어 첫 승인 줄을 새 승인 줄 자리에 쓰고 상태만
     * 바꾼다. 묶음 닫기는 승인 줄 상태와 실패 까닭으로만 정한다.
     */
    private ConnectorAction approveAttachedCard(ConnectorAction waiting, String status, String errorCode) {
        inTransaction(() -> flows.approvedForPayment(waiting.paymentRootId(), actions.findById(waiting.id()).orElseThrow()));
        jdbc.update("update connector_action set status = ?, error_code = ? where id = ?", status, errorCode, waiting.id());
        return reload(waiting);
    }


    private Optional<Long> attach(String product, Instant expiry) {
        return new TransactionTemplate(transactionManager).execute(status -> flows.reapproving(user.id(), null, conversationId(), product, expiry));
    }


    private void inTransaction(Runnable work) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> work.run());
    }


    private static PaymentOrderReport.Line paidLine(Instant at) {
        return new PaymentOrderReport.Line(PRODUCT, 15900L, 2, at, null, PaymentOrderReport.Source.PAYMENTS, "결제완료");
    }


    private ConnectorAction root(ConnectorAction approval) {
        return actions.findById(reload(approval).paymentRootId()).orElseThrow();
    }


    private PaymentFlow flowOf(ConnectorAction approval) {
        return codec.open(root(approval)).orElseThrow();
    }


    private ConnectorAction reload(ConnectorAction action) {
        return actions.findByPublicId(action.publicId()).orElseThrow();
    }
}
