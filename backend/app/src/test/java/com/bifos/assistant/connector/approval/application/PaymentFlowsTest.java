package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.connector.payment.application.dto.PaymentJudgement;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.financial.domain.PurchasePaymentEvidence;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.connector.handoff.application.StoppedWorkRelease;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.StopReleaseResult;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.payment.application.PaymentContinuations;
import com.bifos.assistant.connector.payment.application.PaymentFlows;
import com.bifos.assistant.connector.payment.application.PaymentHandoffGuards;
import com.bifos.assistant.connector.payment.application.PaymentJudgeExecutor;
import com.bifos.assistant.connector.payment.application.PaymentScreens;
import com.bifos.assistant.connector.payment.domain.PaymentEntry;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorApprovedExecution;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.testsupport.MysqlCase;
import com.bifos.assistant.testsupport.PaymentReports;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.QueryTimeoutException;
import tools.jackson.databind.JsonNode;

/**
 * 결제 묶음의 인증 넘기기를 공개 진입점(마침 단추, 화면 열림 신호, 내역 보고)으로 끝까지 돌려 본다. 화면 판단은 대역으로 정하고, 판단과 다시 누르기는 같은 스레드에서
 * 돈다. 결제는 대역 실행기에만 보내고 실제 결제는 하지 않는다.
 */
class PaymentFlowsTest extends ProductOfferTestBase {
    /** 다시 준비가 읽을 새 주문서다. 탭과 문서, 주문서 번호는 새로 받는다. */
    private static final String SHEET = """
            {"status":"READY","tab":"TAB3","document":"DOC2","checkoutRef":"DRAFT2","button":"BUTTON1","product":"1234567",
             "title":"두유","options":["빨강"],"quantity":2,"currency":"KRW","orderTotalKrw":18900,
             "usablePointsKrw":3000,"allAvailable":true,"noneAvailable":true,"requiresConsent":false,
             "cards":[{"ref":"ONLYINSERVER","label":"카드 ••12"}],"lastCardRef":"ONLYINSERVER"}
            """;

    @Autowired
    PaymentFlows flows;
    @Autowired
    ConnectorHandoffs handoffCards;
    @Autowired
    PaymentFlowCodec codec;
    @Autowired
    PaymentJudgeExecutor judges;
    @Autowired
    PaymentScreens paymentScreens;
    @Autowired
    PaymentContinuations continuations;
    @Autowired
    PaymentHandoffGuards guards;
    @Autowired
    AgentExecutionRepository executions;
    @Autowired
    StoppedWorkRelease stoppedWork;
    @Autowired
    ChatService chat;
    @Autowired
    AppUserRepository appUsers;


    @BeforeEach
    void runInline() {
        doAnswer(invocation -> {
            ((Runnable)invocation.getArgument(0)).run();
            return true;
        }).when(judges).submit(any());
        doNothing().when(continuations).request(any(), any());
    }


    @AfterEach
    void forgetSubtasks() {
        // 남은 줄의 일 번호가 뒤에 도는 테스트가 만든 하위 작업의 번호와 겹치면 그 일을 다른 사용자의 것으로 본다
        // 하위 작업에 묶인 채 도는 실행이 남으면 뒤에 도는 하위 작업 테스트의 정리가 끝나지 않는다
        jdbc.update("update agent_execution set subtask_id = null, delegation_key = null where user_id = ?", user.id());
        jdbc.update("delete from delegated_subtask where user_id = ?", user.id());
    }


    @Test
    @DisplayName("인증 넘기기에서 끝냈어요를 누르고 화면이 승인한 주문의 완료면 묶음과 승인 줄을 완료로 닫는다")
    void closesDoneWhenScreenShowsCompletedOrder() throws Exception {
        var waiting = authenticationHanded();
        var origin = executions.findById(waiting.originExecutionId()).orElseThrow();
        Long tree = origin.treeRootId() != null ? origin.treeRootId() : origin.id();
        assertThat(guards.open(tree)).as("사람에게 넘긴 동안 그 실행 트리의 화면 조작을 막는다").isTrue();
        assertThat(guards.open(tree + 1000)).as("다른 실행 트리는 막지 않는다").isFalse();
        judgeAs(new PaymentJudgement(PaymentJudgement.Screen.COMPLETED, true, 15900L, 2));

        assertThat(handoffButtons.close(user, conversationId(), waiting.publicId(), HandoffCloseOutcome.DONE))
            .isEqualTo(HandoffCloseResult.CHECKING);

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.DONE);
        assertThat(reload(waiting).status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(guards.open(tree)).as("묶음이 끝나면 막지 않는다").isFalse();
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("끝냈어요 뒤 화면을 읽지 못하면 내역 읽기를 시키고, 내역에 그 주문이 있으면 완료로 닫는다")
    void looksUpAfterFinishAndClosesDoneWhenFound() throws Exception {
        var waiting = authenticationHanded();
        judgeAs(new PaymentJudgement(PaymentJudgement.Screen.UNREADABLE, false, null, null));
        handoffButtons.close(user, conversationId(), waiting.publicId(), HandoffCloseOutcome.DONE);
        var lookup = flowOf(waiting);
        assertThat(lookup.phase()).isEqualTo(PaymentPhase.LOOKUP);
        verify(continuations).request(any(), any());

        judgeOrdersAs("FOUND");
        flows.report(user.id(), conversationId(), null, lookup.lookup().lookupId(), report(List.of(paidLine(now))));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.DONE);
        assertThat(reload(waiting).status()).isEqualTo(ActionStatus.SUCCEEDED);
    }


    @Test
    @DisplayName("끝냈어요 뒤 내역에 그 주문이 없으면 다시 누르지 않고 결과 모름으로 닫는다")
    void finishWithoutOrderIsUnknownWithoutResubmit() throws Exception {
        var waiting = authenticationHanded();
        judgeAs(new PaymentJudgement(PaymentJudgement.Screen.UNREADABLE, false, null, null));
        handoffButtons.close(user, conversationId(), waiting.publicId(), HandoffCloseOutcome.DONE);

        flows.report(user.id(), conversationId(), null, flowOf(waiting).lookup().lookupId(), report(List.of()));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertUnknownPayment(reload(waiting));
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("열 때 만료된 인증 화면이고 내역에 주문이 없으면 새 주문서로 한 번만 다시 누르고, 두 번째 claim 은 새 증거로만 통과해 완료로 닫는다")
    void resubmitsOnceWithFreshEvidence() throws Exception {
        var waiting = authenticationHanded();
        var firstClaim = contents.findById(waiting.id()).orElseThrow().consumedAt();
        var first = new ArrayList<PurchasePaymentEvidence>();
        first.add(JSON.readValue(sentArgs().get(0), PurchasePaymentEvidence.class));
        reprepareAs(sheet -> sheet);
        doAnswer(invocation -> {
            ConnectorApprovedExecution next = invocation.getArgument(3);
            assertThatThrownBy(() -> claims.claim(claimInput(next, first.getFirst())))
                .as("처음 증거로는 두 번째 claim 을 받지 않는다").isInstanceOf(ApiException.class);
            consumePayment(next);
            var evidence = JSON.readValue(next.argsJson(), PurchasePaymentEvidence.class);
            return CallResult.success(JSON.createObjectNode().put("status", "CONFIRMED").put("document", evidence.document())
                .put("checkoutRef", evidence.checkoutRef()).put("orderRef", "ORDER2"));
        }).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());

        openExpiredAndFindNothing(waiting);

        var row = contents.findById(waiting.id()).orElseThrow();
        assertThat(row.consumedAt()).as("첫 claim 시각은 비우지 않는다").isEqualTo(firstClaim);
        assertThat(row.resubmitClaimedAt()).isNotNull();
        assertThat(reload(waiting).status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(reload(waiting).handoff().outcome()).isEqualTo(HandoffOutcome.SUPERSEDED);
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.DONE);
        assertThat(JSON.readTree(sentArgs().get(1)).path("checkoutRef").stringValue()).isEqualTo("DRAFT2");
    }


    @Test
    @DisplayName("인증이 만료돼 다시 제출하려는데 다른 구매가 제출 중이면 스레드를 쥐지 않고 미뤘다가, 그 제출이 끝난 뒤 한 번만 다시 누른다")
    void resubmitWaitsForOtherPurchase() throws Exception {
        var waiting = authenticationHanded();
        reprepareAs(sheet -> sheet);
        Long other = otherPurchaseSubmitting();
        scheduler.capture();

        openExpiredAndFindNothing(waiting);
        lookForSubmissionTurn();
        assertThat(sentArgs()).as("기다리는 동안 다시 보내지 않는다").hasSize(1);
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.RESUBMITTING);

        otherPurchaseEnded(other);
        lookForSubmissionTurn();
        assertThat(sentArgs()).as("처음 제출과 다시 누르기 한 번이다").hasSize(2);
        assertThat(scheduler.drain()).as("남은 예약이 없다").isEmpty();
    }


    @Test
    @DisplayName("다시 제출을 기다리는 동안 새 주문서의 금액이 바뀌면, 차례가 나도 누르지 않고 결과 모름으로 닫는다")
    void resubmitChecksAmountAfterWaiting() throws Exception {
        var waiting = authenticationHanded();
        reprepareAs(sheet -> sheet);
        Long other = otherPurchaseSubmitting();
        scheduler.capture();
        openExpiredAndFindNothing(waiting);

        reprepareAs(sheet -> sheet.replace("18900", "19900"));
        otherPurchaseEnded(other);
        lookForSubmissionTurn();

        assertThat(sentArgs()).hasSize(1);
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
    }


    @Test
    @DisplayName("인증이 만료돼 다시 제출하려는데 다른 구매가 2분 안에 끝나지 않으면, 다시 누르지 않고 결과 모름으로 닫는다")
    void resubmitGivesUpAfterTwoMinutes() throws Exception {
        var waiting = authenticationHanded();
        reprepareAs(sheet -> sheet);
        Long other = otherPurchaseSubmitting();
        scheduler.capture();
        openExpiredAndFindNothing(waiting);

        clock.advance(Duration.ofMinutes(2));
        lookForSubmissionTurn();

        assertThat(sentArgs()).as("처음 제출 한 번뿐이다").hasSize(1);
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        otherPurchaseEnded(other);
        assertThat(scheduler.drain()).as("나중에 차례가 나도 다시 누르지 않는다").isEmpty();
    }


    @Test
    @DisplayName("다시 준비한 주문서의 금액이 승인값과 다르면 다시 누르지 않고 결과 모름으로 닫는다")
    void doesNotResubmitWhenAmountChanged() throws Exception {
        var waiting = authenticationHanded();
        reprepareAs(sheet -> sheet.replace("18900", "19900"));

        openExpiredAndFindNothing(waiting);

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertUnknownPayment(reload(waiting));
        assertThat(contents.findById(waiting.id()).orElseThrow().resubmitEvidence()).isNull();
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("두 번째 시도가 누르기 전에 멈춰도 직접 마치라고 하지 않고 결과 모름과 탭 확인으로 닫으며, 그 탭 확인 카드는 새로 띄운 인증 화면이라고 알리지 않는다")
    void unclaimedSecondAttemptIsUnknown() throws Exception {
        var waiting = authenticationHanded();
        reprepareAs(sheet -> sheet);
        doReturn(CallResult.success(JSON.readTree("{\"status\":\"CHANGED\",\"orderTotalKrw\":19900}")))
            .when(hermes).executeApproved(anyString(), anyString(), anyString(), any());

        openExpiredAndFindNothing(waiting);

        var settled = reload(waiting);
        assertUnknownPayment(settled);
        assertThat(settled.errorCode()).as("직접 마치세요 안내를 내지 않는다").isNull();
        assertThat(settled.handoff().need()).isEqualTo(HandoffNeed.TAB_CHECK);
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(handoffCards.open(user, conversationId())).singleElement()
            .satisfies(card -> assertThat(card.reopened()).as("탭 확인은 새로 띄운 인증 화면이 아니다").isFalse());
    }


    @Test
    @DisplayName("다시 누른 결제가 다시 본인 확인을 요구하면 새 30분을 받고 묶음은 다시 넘김 상태이며, 카드는 확인 안내를 그대로 둔 채 만료돼 새로 띄운 화면이라고 알린다")
    void secondAuthenticationGetsFreshThirtyMinutes() throws Exception {
        var waiting = authenticationHanded();
        Instant later = now.plus(Duration.ofMinutes(10));
        clock.set(later);
        reprepareAs(sheet -> sheet);
        doAnswer(invocation -> {
            consumePayment(invocation.getArgument(3));
            return CallResult.success(JSON.readTree("{\"status\":\"AUTH_REQUIRED\"}"));
        }).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());

        var firstCard = handoffCards.open(user, conversationId()).getFirst();
        assertThat(firstCard.reopened()).as("처음 띄운 인증 화면이다").isFalse();

        openExpiredAndFindNothing(waiting);

        assertThat(handoffCards.open(user, conversationId())).singleElement().satisfies(card -> {
            assertThat(card.handoffId()).isEqualTo(waiting.publicId());
            assertThat(card.reopened()).as("만료돼 새로 띄운 화면이라고 알린다").isTrue();
            assertThat(card.note()).as("이미 있는 확인 안내는 그대로 둔다").isEqualTo(firstCard.note()).isEqualTo("인증 뒤에 주문이 확인되면 결제 완료로 표시해요.");
        });
        judgeAs(PaymentJudgement.of(PaymentJudgement.Screen.ACTIVE));
        flows.view(user.id(), conversationId(), waiting.publicId(), true);
        assertThat(handoffCards.open(user, conversationId())).as("새 화면을 연 뒤에도 까닭을 보인다").singleElement()
            .satisfies(card -> assertThat(card.reopened()).isTrue());

        var again = reload(waiting);
        assertThat(again.status()).isEqualTo(ActionStatus.WAITING);
        assertThat(again.expiresAt()).isEqualTo(later.plus(Duration.ofMinutes(30)));
        assertThat(again.handoff().need()).isEqualTo(HandoffNeed.PAYMENT_AUTH);
        assertThat(again.handoff().closedAt()).isNull();
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.HANDED);
    }


    @Test
    @DisplayName("한 번 연 인증 기다림이 수명 일정으로 끝나면 넘김 상태의 묶음도 결과 모름으로 닫힌다")
    void endStaleClosesHandedFlow() throws Exception {
        var waiting = authenticationHanded();
        // 한 번도 열지 않은 인증은 할 일로 내린다(PaymentRemindersTest). 여기서는 열어 결제 중 화면을 본 뒤 넘김 상태로 돌아온 묶음이다
        judgeAs(PaymentJudgement.of(PaymentJudgement.Screen.ACTIVE));
        flows.view(user.id(), conversationId(), waiting.publicId(), true);
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.HANDED);

        assertThat(resumes.endStale(now.plus(Duration.ofMinutes(31)))).isPositive();

        assertUnknownPayment(reload(waiting));
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
    }


    @Test
    @DisplayName("인증하지 않을래요를 누르면 화면이 결제 중이어도 화면 판단과 확정 단추 판단 없이 내역만 읽고, 내역에 없으면 다시 누르지 않고 결과 모름으로 닫는다")
    void stopAuthenticationOnlyLooksUpOrders() throws Exception {
        var waiting = authenticationHanded();
        judgeAs(PaymentJudgement.of(PaymentJudgement.Screen.ACTIVE));

        HandoffCloseResult result = handoffButtons.close(user, conversationId(), waiting.publicId(), HandoffCloseOutcome.STOP);

        assertThat(result).isEqualTo(HandoffCloseResult.CHECKING);
        PaymentFlow lookup = flowOf(waiting);
        assertThat(lookup.phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(lookup.lookup().entry()).as("마침 단추 뒤 규칙으로 읽는다").isEqualTo(PaymentEntry.FINISH);
        assertThat(reload(waiting).handoff().outcome()).isEqualTo(HandoffOutcome.STOPPED);
        verify(paymentScreens, never()).judge(any(), any(), any(), any(), any());
        verify(paymentScreens, never()).confirmTarget(any(), any(), any(), any(), any());
        verify(continuations).request(any(), any());

        flows.report(user.id(), conversationId(), null, lookup.lookup().lookupId(), report(List.of()));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(contents.findById(waiting.id()).orElseThrow().confirmClaimedAt()).isNull();
        assertUnknownPayment(reload(waiting));
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("인증하지 않을래요 뒤 내역에 그 주문이 있으면 완료로 닫는다")
    void stopAuthenticationClosesDoneWhenOrderFound() throws Exception {
        var waiting = authenticationHanded();

        handoffButtons.close(user, conversationId(), waiting.publicId(), HandoffCloseOutcome.STOP);
        judgeOrdersAs("FOUND");
        flows.report(user.id(), conversationId(), null, flowOf(waiting).lookup().lookupId(), report(List.of(paidLine(now))));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.DONE);
        assertThat(reload(waiting).status()).isEqualTo(ActionStatus.SUCCEEDED);
    }


    @Test
    @DisplayName("열기 판단이 도는 중에 인증하지 않을래요를 누르면 늦게 온 판단이 결제 중이어도 확정 단추로 가지 않고 내역 읽기에 남는다")
    void stopDuringOpenJudgementDropsLateJudgement() throws Exception {
        var waiting = authenticationHanded();
        List<Runnable> queued = new ArrayList<>();
        doAnswer(invocation -> queued.add(invocation.getArgument(0))).when(judges).submit(any());
        judgeAs(PaymentJudgement.of(PaymentJudgement.Screen.ACTIVE));
        flows.view(user.id(), conversationId(), waiting.publicId(), true);
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.CHECKING);

        handoffButtons.close(user, conversationId(), waiting.publicId(), HandoffCloseOutcome.STOP);
        queued.forEach(Runnable::run);

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(flowOf(waiting).lookup().entry()).isEqualTo(PaymentEntry.FINISH);
        verify(paymentScreens, never()).confirmTarget(any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("열기 판단이 결제 중으로 끝나 넘김 상태로 돌아온 직후 인증하지 않을래요를 눌러도 확정 단추를 보지 않고 내역 읽기로 간다")
    void stopRightAfterOpenJudgementOnlyLooksUp() throws Exception {
        var waiting = authenticationHanded();
        judgeAs(PaymentJudgement.of(PaymentJudgement.Screen.ACTIVE));
        flows.view(user.id(), conversationId(), waiting.publicId(), true);
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.HANDED);

        handoffButtons.close(user, conversationId(), waiting.publicId(), HandoffCloseOutcome.STOP);

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(flowOf(waiting).lookup().entry()).isEqualTo(PaymentEntry.FINISH);
        verify(paymentScreens, times(1)).judge(any(), any(), any(), any(), any());
        verify(paymentScreens, never()).confirmTarget(any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("열기 판단이 도는 중에 인증을 마쳤어요를 누르면 판단 결과를 마침 단추 규칙으로 적는다(만료는 내역 읽기, 내역 없음은 다시 누르지 않고 결과 모름)")
    void finishDuringOpenJudgementFollowsFinishRules() throws Exception {
        var waiting = authenticationHanded();
        List<Runnable> queued = new ArrayList<>();
        doAnswer(invocation -> queued.add(invocation.getArgument(0))).when(judges).submit(any());
        judgeAs(PaymentJudgement.of(PaymentJudgement.Screen.EXPIRED));
        flows.view(user.id(), conversationId(), waiting.publicId(), true);

        handoffButtons.close(user, conversationId(), waiting.publicId(), HandoffCloseOutcome.DONE);
        assertThat(flowOf(waiting).checkFrom()).isEqualTo(PaymentEntry.FINISH);
        assertThat(queued).as("판단을 새로 시작하지 않는다").hasSize(1);
        queued.forEach(Runnable::run);

        PaymentFlow lookup = flowOf(waiting);
        assertThat(lookup.phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(lookup.lookup().entry()).isEqualTo(PaymentEntry.FINISH);
        flows.report(user.id(), conversationId(), null, lookup.lookup().lookupId(), report(List.of()));
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("다시 누르기로 바뀐 뒤 봉인 전에 인증하지 않을래요를 누르면 결제 단추를 다시 누르지 않고 결과 모름으로 닫는다")
    void stopBeforeResubmitSealDoesNotResubmit() throws Exception {
        var waiting = authenticationHanded();
        doAnswer(invocation -> {
            // 다시 준비가 도는 사이(묶음은 이미 다시 누르기, 봉인 전)에 사람이 카드를 닫는다
            assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.RESUBMITTING);
            handoffButtons.close(user, conversationId(), waiting.publicId(), HandoffCloseOutcome.STOP);
            assertThat(reload(waiting).handoff().outcome()).isEqualTo(HandoffOutcome.STOPPED);
            return CallResult.success(JSON.readTree(SHEET));
        }).when(hermes).prepareOffer(anyString(), anyString(), anyString(), anyString());

        openExpiredAndFindNothing(waiting);

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertUnknownPayment(reload(waiting));
        assertThat(contents.findById(waiting.id()).orElseThrow().resubmitEvidence()).as("새 증거를 봉인하지 않는다").isNull();
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("다시 누르기로 바뀐 뒤 봉인 전에 인증을 마쳤어요를 누르면 결제 단추를 다시 누르지 않고 결과 모름으로 닫는다")
    void finishBeforeResubmitSealDoesNotResubmit() throws Exception {
        var waiting = authenticationHanded();
        doAnswer(invocation -> {
            assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.RESUBMITTING);
            handoffButtons.close(user, conversationId(), waiting.publicId(), HandoffCloseOutcome.DONE);
            assertThat(reload(waiting).handoff().outcome()).isEqualTo(HandoffOutcome.DONE);
            return CallResult.success(JSON.readTree(SHEET));
        }).when(hermes).prepareOffer(anyString(), anyString(), anyString(), anyString());

        openExpiredAndFindNothing(waiting);

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertUnknownPayment(reload(waiting));
        assertThat(contents.findById(waiting.id()).orElseThrow().resubmitEvidence()).as("새 증거를 봉인하지 않는다").isNull();
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @ParameterizedTest(name = "{0}")
    @EnumSource(value = HandoffCloseOutcome.class, names = {"DONE", "STOP"})
    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @DisplayName("만료로 본 화면 판단을 적으려고 기다리는 사이 인증을 마쳤어요나 인증하지 않을래요가 먼저 커밋되면, 그 응답을 덮어쓰지 않고 내역이 비어도 같은 승인으로 다시 누르지 않는다")
    void answerCommittedWhileJudgementWaitsIsKept(HandoffCloseOutcome answer) throws Exception {
        var waiting = authenticationHanded();
        reprepareAs(sheet -> sheet);
        List<Runnable> queued = new ArrayList<>();
        doAnswer(invocation -> queued.add(invocation.getArgument(0))).when(judges).submit(any());
        judgeAs(PaymentJudgement.of(PaymentJudgement.Screen.EXPIRED));
        flows.view(user.id(), conversationId(), waiting.publicId(), true);
        assertThat(flowOf(waiting).checkFrom()).isEqualTo(PaymentEntry.OPEN);

        PaymentLockRace.commitWhileWaiting(jdbc, manager, waiting.paymentRootId(),
            () -> handoffButtons.close(user, conversationId(), waiting.publicId(), answer), queued.removeFirst());

        var lookup = flowOf(waiting);
        assertThat(lookup.phase()).isEqualTo(PaymentPhase.LOOKUP);
        flows.report(user.id(), conversationId(), null, lookup.lookup().lookupId(), report(List.of()));
        queued.forEach(Runnable::run);
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
        assertThat(lookup.lookup().entry()).as("사람의 응답이 남는다").isEqualTo(PaymentEntry.FINISH);
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
    }


    @Test
    @DisplayName("다시 누르지 못한 결과를 적으려고 기다리는 사이 묶음이 이미 닫히고 다시 찾기로 새 승인을 기다리면, 옛 상태로 판단해 다시 결과 모름으로 덮어쓰지 않는다")
    void givingUpKeepsStateCommittedWhileWaiting() throws Exception {
        var waiting = authenticationHanded();
        reprepareAs(sheet -> sheet.replace("READY", "CHANGED"));
        List<Runnable> queued = new ArrayList<>();
        doAnswer(invocation -> queued.add(invocation.getArgument(0))).when(judges).submit(any());
        judgeAs(PaymentJudgement.of(PaymentJudgement.Screen.EXPIRED));
        flows.view(user.id(), conversationId(), waiting.publicId(), true);
        queued.removeFirst().run();
        flows.report(user.id(), conversationId(), null, flowOf(waiting).lookup().lookupId(), report(List.of()));
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.RESUBMITTING);

        PaymentLockRace.commitWhileWaiting(jdbc, manager, waiting.paymentRootId(), () -> tx().executeWithoutResult(status -> {
            users.findByIdForUpdate(user.id()).orElseThrow();
            flows.resubmitInterrupted(waiting.paymentRootId(), waiting.id());
            flows.report(user.id(), conversationId(), null, null, report(List.of()));
        }), queued.removeFirst());

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.REAPPROVING);
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("열어서 시작한 내역 읽기 중에 인증하지 않을래요를 누르면 들어온 길만 마침 단추로 바뀌고, 내역에 없어도 다시 누르지 않고 결과 모름으로 닫는다")
    void stopDuringOpenLookupSwitchesEntryWithoutResubmit() throws Exception {
        var waiting = authenticationHanded();
        judgeAs(new PaymentJudgement(PaymentJudgement.Screen.EXPIRED, false, null, null));
        flows.view(user.id(), conversationId(), waiting.publicId(), true);
        var lookup = flowOf(waiting);
        assertThat(lookup.phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(lookup.lookup().entry()).isEqualTo(PaymentEntry.OPEN);

        handoffButtons.close(user, conversationId(), waiting.publicId(), HandoffCloseOutcome.STOP);

        var switched = flowOf(waiting);
        assertThat(switched.phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(switched.lookup().entry()).isEqualTo(PaymentEntry.FINISH);
        assertThat(switched.lookup().lookupId()).as("기다리던 내역 읽기는 그대로다").isEqualTo(lookup.lookup().lookupId());
        flows.report(user.id(), conversationId(), null, lookup.lookup().lookupId(), report(List.of()));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertUnknownPayment(reload(waiting));
        assertThat(contents.findById(waiting.id()).orElseThrow().resubmitClaimedAt()).as("다시 누르기를 시작하지 않는다").isNull();
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("다시 누르는 동안 주기 정리가 끊긴 승인 줄을 끝내면 다시 누르기 중인 묶음도 결과 모름으로 닫고, 늦게 온 결과는 묶음을 바꾸지 않는다")
    void staleSweepClosesResubmittingFlow() throws Exception {
        var waiting = authenticationHanded();
        reprepareAs(sheet -> sheet);
        doAnswer(invocation -> {
            consumePayment(invocation.getArgument(3));
            assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.RESUBMITTING);
            assertThat(approvalCards.markStale(now.plus(Duration.ofHours(1)), now.plus(Duration.ofHours(1)))).isPositive();
            assertThat(flowOf(waiting).phase()).as("settleAll 의 hook 이 닫는다").isEqualTo(PaymentPhase.UNKNOWN);
            return CallResult.success(JSON.readTree("{\"status\":\"CONFIRMED\",\"orderRef\":\"ORDER2\"}"));
        }).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());

        openExpiredAndFindNothing(waiting);

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(reload(waiting).status()).isEqualTo(ActionStatus.UNKNOWN);
    }


    @Test
    @DisplayName("열 때 만료되고 내역에 표기가 다른 같은 주문만 있으면 판정 모델의 있음을 따라 다시 누르지 않고 완료로 닫는다(글자가 겹치지 않아도 두 번 결제하지 않는다)")
    void differentNotationOfSameOrderClosesDoneWithoutResubmit() throws Exception {
        var waiting = authenticationHanded();
        reprepareAs(sheet -> sheet);

        String reply = openExpiredAndReport(waiting, "FOUND", ordered("삼다수 2L 12개", 15900L));

        assertThat(reply).contains("결제 완료로 닫았다");
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.DONE);
        assertThat(reload(waiting).status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(contents.findById(waiting.id()).orElseThrow().resubmitClaimedAt()).as("다시 누르기를 시작하지 않는다").isNull();
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("열 때 만료되고 내역에 다른 주문만 있어 판정 모델이 없음으로 답하면 30분 안에 같은 승인으로 한 번만 다시 누른다")
    void otherOrderOnlyResubmitsOnce() throws Exception {
        var waiting = authenticationHanded();
        reprepareAs(sheet -> sheet);
        doAnswer(invocation -> {
            ConnectorApprovedExecution next = invocation.getArgument(3);
            consumePayment(next);
            var evidence = JSON.readValue(next.argsJson(), PurchasePaymentEvidence.class);
            return CallResult.success(JSON.createObjectNode().put("status", "CONFIRMED").put("document", evidence.document())
                .put("checkoutRef", evidence.checkoutRef()).put("orderRef", "ORDER2"));
        }).when(hermes).executeApproved(anyString(), anyString(), anyString(), any());

        String reply = openExpiredAndReport(waiting, "NONE", ordered("무선 마우스 M2", 29000L));

        assertThat(reply).contains("결제 단추를 한 번 다시 누른다");
        assertThat(contents.findById(waiting.id()).orElseThrow().resubmitClaimedAt()).isNotNull();
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.DONE);
        assertThat(sentArgs()).hasSize(2);
    }


    @Test
    @DisplayName("판정 모델이 없음으로 답해도 승인한 금액과 같은 줄이 9시간 앞선 시각으로 보이면 다시 누르지 않고 결과 모름으로 닫으며, 결제되지 않았다고 전하지 않게 한다")
    void sameAmountHoursEarlierDoesNotResubmit() throws Exception {
        var waiting = authenticationHanded();
        reprepareAs(sheet -> sheet);
        var earlier = new PaymentOrderReport.Line("삼다수 2L 12개", 15900L, 2, now.minus(Duration.ofHours(9)), null, PaymentOrderReport.Source.ORDERS, "주문접수");

        String reply = openExpiredAndReport(waiting, "NONE", earlier);

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(reply).contains("결제되지 않았다고 전하지 않는다", "앞선 승인을 다시 쓰지 않고 새 카드를 열어 다시 승인받는다");
        assertThat(contents.findById(waiting.id()).orElseThrow().resubmitClaimedAt()).as("다시 누르기를 시작하지 않는다").isNull();
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("판정 모델이 모르겠다고 답하면 다시 누르지 않고 결과 모름으로 닫으며, 애매한 까닭을 외부 글로 감싸 비서에게 돌려준다")
    void unsureClosesUnknownWithReason() throws Exception {
        var waiting = authenticationHanded();
        reprepareAs(sheet -> sheet);

        String reply = openExpiredAndReport(waiting, "UNSURE", ordered("삼다수 2L 12개", 15900L));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertUnknownPayment(reload(waiting));
        assertThat(reply).startsWith("결제가 됐는지 확인하지 못했다").contains("<external-data>").contains("테스트 판정");
        assertThat(contents.findById(waiting.id()).orElseThrow().resubmitClaimedAt()).isNull();
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("판정 모델의 답을 읽지 못하면 모르겠다와 같이 보아 다시 누르지 않고 결과 모름으로 닫는다")
    void brokenJudgeAnswerDoesNotResubmit() throws Exception {
        var waiting = authenticationHanded();
        reprepareAs(sheet -> sheet);
        judgeAs(new PaymentJudgement(PaymentJudgement.Screen.EXPIRED, false, null, null));
        flows.view(user.id(), conversationId(), waiting.publicId(), true);
        judgeRuns.answer("없는 것 같아요");

        flows.report(user.id(), conversationId(), null, flowOf(waiting).lookup().lookupId(), report(List.of(ordered("삼다수 2L 12개", 15900L))));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("내역의 같은 주문 금액이 승인액을 넘거나 보이지 않으면 완료로 닫지 않고, 다시 누르지도 않고 결과 모름으로 닫아 금액 확인을 안내한다")
    void foundOverApprovalIsNotCompletion() throws Exception {
        var waiting = authenticationHanded();
        reprepareAs(sheet -> sheet);
        judgeAs(new PaymentJudgement(PaymentJudgement.Screen.EXPIRED, false, null, null));
        flows.view(user.id(), conversationId(), waiting.publicId(), true);
        judgeOrdersAs("FOUND");

        String reply = flows.report(user.id(), conversationId(), null, flowOf(waiting).lookup().lookupId(), report(List.of(ordered("삼다수 2L 12개", 18901L))));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertUnknownPayment(reload(waiting));
        assertThat(reply).contains("승인한 금액을 넘거나");
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @ParameterizedTest(name = "비었다고 본 근거를 적음={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("줄이 없는 내역은 근거가 없거나 판정 모델이 모르겠다고 하면 결제되지 않았다고 보지 않고 결과 모름으로 닫아 내역 확인을 안내한다")
    void emptyHistoryWithoutProofClosesUnknown(boolean grounded) throws Exception {
        var waiting = authenticationHanded();
        reprepareAs(sheet -> sheet);
        judgeAs(new PaymentJudgement(PaymentJudgement.Screen.EXPIRED, false, null, null));
        flows.view(user.id(), conversationId(), waiting.publicId(), true);
        judgeOrdersAs(grounded ? "UNSURE" : "NONE");

        String reply = flows.report(user.id(), conversationId(), null, flowOf(waiting).lookup().lookupId(),
            grounded ? report(List.of()) : new PaymentOrderReport(true, List.of()));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertUnknownPayment(reload(waiting));
        assertThat(reply).startsWith("결제가 됐는지 확인하지 못했다");
        assertThat(contents.findById(waiting.id()).orElseThrow().resubmitClaimedAt()).isNull();
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("시간대 표시가 없던 주문 시각이 결제를 보낸 때와 어긋나면 판정 모델이 같은 주문이라고 해도 완료로 닫지 않고 시각 확인을 안내한다")
    void unmarkedMismatchedTimeIsNotCompletion() throws Exception {
        var waiting = authenticationHanded();
        reprepareAs(sheet -> sheet);

        String reply = openExpiredAndReport(waiting, "FOUND", new PaymentOrderReport.Line("삼다수 2L 12개", 15900L, 2, now.minus(Duration.ofHours(9)), null,
            PaymentOrderReport.Source.ORDERS, "주문접수"));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertUnknownPayment(reload(waiting));
        assertThat(reply).contains("시간대 표시가 없는 주문 시각이 결제를 보낸 때와 맞지 않아");
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("판정이 도는 사이 사람이 인증을 마쳤어요를 누르면, 늦게 온 없음 판정으로 다시 누르지 않고 결과 모름으로 닫는다")
    void finishWhileJudgingOrdersDoesNotResubmit() throws Exception {
        var waiting = authenticationHanded();
        reprepareAs(sheet -> sheet);
        judgeAs(new PaymentJudgement(PaymentJudgement.Screen.EXPIRED, false, null, null));
        flows.view(user.id(), conversationId(), waiting.publicId(), true);
        assertThat(flowOf(waiting).lookup().entry()).isEqualTo(PaymentEntry.OPEN);
        judgeRuns.answer(run -> {
            handoffButtons.close(user, conversationId(), waiting.publicId(), HandoffCloseOutcome.DONE);
            assertThat(flowOf(waiting).lookup().entry()).isEqualTo(PaymentEntry.FINISH);
            return orderVerdict("NONE");
        });

        flows.report(user.id(), conversationId(), null, flowOf(waiting).lookup().lookupId(), report(List.of(ordered("무선 마우스 M2", 29000L))));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(contents.findById(waiting.id()).orElseThrow().resubmitClaimedAt()).as("다시 누르기를 시작하지 않는다").isNull();
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("첫 판정이 답을 주지 못해 한 번 더 묻는 사이 사람이 인증을 마쳤어요를 누르면, 두 번째의 없음 답으로 다시 누르지 않고 결과 모름으로 닫는다")
    void finishWhileAskingJudgeAgainDoesNotResubmit() throws Exception {
        var waiting = authenticationHanded();
        reprepareAs(sheet -> sheet);
        judgeAs(new PaymentJudgement(PaymentJudgement.Screen.EXPIRED, false, null, null));
        flows.view(user.id(), conversationId(), waiting.publicId(), true);
        var asked = new AtomicInteger();
        judgeRuns.answer(run -> {
            if (asked.incrementAndGet() == 1) {
                return null;
            }
            handoffButtons.close(user, conversationId(), waiting.publicId(), HandoffCloseOutcome.DONE);
            assertThat(flowOf(waiting).lookup().entry()).isEqualTo(PaymentEntry.FINISH);
            return orderVerdict("NONE");
        });

        flows.report(user.id(), conversationId(), null, flowOf(waiting).lookup().lookupId(), report(List.of(ordered("무선 마우스 M2", 29000L))));

        assertThat(asked).hasValue(2);
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(contents.findById(waiting.id()).orElseThrow().resubmitClaimedAt()).as("다시 누르기를 시작하지 않는다").isNull();
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("화면을 판단하는 동안 대화에 글을 보낸 뒤 서버가 대신 인증 카드를 닫아도, 응답이 결제 묶음에 전달돼 내역이 비면 다시 누르지 않는다")
    void closeByServerAfterNewMessageDoesNotResubmit() throws Exception {
        var waiting = authenticationHanded();
        reprepareAs(sheet -> sheet);
        List<Runnable> queued = new ArrayList<>();
        doAnswer(invocation -> queued.add(invocation.getArgument(0))).when(judges).submit(any());
        judgeAs(PaymentJudgement.of(PaymentJudgement.Screen.EXPIRED));
        flows.view(user.id(), conversationId(), waiting.publicId(), true);
        messages.save(ChatMessage.fromUser(conversationId(), user.id(), "배송은 언제 와?", reload(waiting).handoff().at().plusSeconds(1)));

        var closed = handoffButtons.closeByServer(user, reload(waiting));
        assertThat(closed.result()).isEqualTo(HandoffCloseResult.CHECKING);
        assertThat(reload(waiting).handoff().outcome()).isEqualTo(HandoffOutcome.DONE);

        queued.removeFirst().run();
        flows.report(user.id(), conversationId(), null, flowOf(waiting).lookup().lookupId(), report(List.of()));
        queued.forEach(Runnable::run);
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertUnknownPayment(reload(waiting));
    }


    @Test
    @DisplayName("대화가 넘어간 것으로 이미 닫혀 저장된 인증 카드는 묶음이 아직 내역을 읽고 있어도, 내역이 비었다고 결제 단추를 다시 누르지 않는다")
    void storedMovedOnCardDoesNotResubmit() throws Exception {
        var waiting = authenticationHanded();
        reprepareAs(sheet -> sheet);
        judgeAs(PaymentJudgement.of(PaymentJudgement.Screen.EXPIRED));
        flows.view(user.id(), conversationId(), waiting.publicId(), true);
        assertThat(handoffCards.close(reload(waiting), false, HandoffOutcome.MOVED_ON)).isTrue();

        flows.report(user.id(), conversationId(), null, flowOf(waiting).lookup().lookupId(), report(List.of()));

        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
    }


    @Test
    @DisplayName("내역을 읽는 동안 이어 하기가 인증 카드를 놓고 같은 일을 다시 시키면, 내역이 비어도 앞선 승인으로 결제 단추를 다시 누르지 않는다")
    void releasedForResumeDoesNotResubmit() throws Exception {
        var waiting = authenticationHanded();
        reprepareAs(sheet -> sheet);
        judgeAs(PaymentJudgement.of(PaymentJudgement.Screen.EXPIRED));
        flows.view(user.id(), conversationId(), waiting.publicId(), true);
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.LOOKUP);

        assertThat(stoppedWork.release(user, waiting.publicId())).isEqualTo(StopReleaseResult.CLOSED);

        flows.report(user.id(), conversationId(), null, flowOf(waiting).lookup().lookupId(), report(List.of()));
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
    }


    @ParameterizedTest(name = "놓은 때={0}")
    @ValueSource(strings = {"만료 판단 중", "다시 준비 중"})
    @DisplayName("만료를 판단하거나 주문서를 다시 준비하는 사이에 이어 하기가 인증 카드를 놓아도, 내역이 비었다고 앞선 승인으로 결제 단추를 다시 누르지 않는다")
    void releasedWhileCheckingDoesNotResubmit(String when) throws Exception {
        var waiting = authenticationHanded();
        doAnswer(invocation -> {
            if (when.equals("다시 준비 중")) {
                assertThat(stoppedWork.release(user, waiting.publicId())).isEqualTo(StopReleaseResult.CLOSED);
            }
            return CallResult.success(JSON.readTree(SHEET));
        }).when(hermes).prepareOffer(anyString(), anyString(), anyString(), anyString());
        doAnswer(invocation -> {
            if (when.equals("만료 판단 중")) {
                assertThat(stoppedWork.release(user, waiting.publicId())).isEqualTo(StopReleaseResult.CLOSED);
            }
            return PaymentJudgement.of(PaymentJudgement.Screen.EXPIRED);
        }).when(paymentScreens).judge(any(), any(), any(), any(), any());
        flows.view(user.id(), conversationId(), waiting.publicId(), true);

        flows.report(user.id(), conversationId(), null, flowOf(waiting).lookup().lookupId(), report(List.of()));

        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
    }


    @Test
    @DisplayName("결제 인증 카드가 열린 대화를 지우면 카드는 닫히고 제출한 결제의 승인 기록과 묶음은 결과 모름으로 남는다")
    void deletingConversationKeepsSubmittedPaymentRecord() throws Exception {
        var waiting = authenticationHanded();
        int before = messages.findByConversationIdOrderByIdAsc(conversationId()).size();

        chat.delete(user, conversationId());
        background.awaitIdle(Duration.ofSeconds(30));

        var kept = reload(waiting);
        assertThat(kept.status()).isEqualTo(ActionStatus.UNKNOWN);
        assertThat(kept.handoff().closedAt()).as("기다림을 끝내며 새로 연 탭 확인 카드도 닫는다").isNotNull();
        assertThat(kept.handoff().outcome()).isEqualTo(HandoffOutcome.STOPPED);
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(messages.findByConversationIdOrderByIdAsc(conversationId())).as("지운 대화에 글을 남기지 않는다").hasSize(before);
        verify(hermes, times(1)).executeApproved(anyString(), anyString(), anyString(), any());
    }


    @Test
    @DisplayName("카드를 닫지 못해도 대화 지우기는 끝나고, 남은 결제 카드는 훑기가 지운 대화에서도 찾아 닫는다")
    void sweepClosesCardLeftByFailedRelease() throws Exception {
        var waiting = authenticationHanded();
        // 기다림 끝내기만 실패하고 그 뒤의 닫기는 할 수 있어도, 카드만 닫지 않는다
        doThrow(new QueryTimeoutException("사용자 줄을 잠그지 못했다"))
            .doAnswer(mockingDetails(appUsers).getMockCreationSettings().getDefaultAnswer()).when(appUsers).findByIdForUpdate(any());

        chat.delete(user, conversationId());
        background.awaitIdle(Duration.ofSeconds(30));

        assertThat(jdbc.queryForObject("select deleted_at from conversation where id = ?", Instant.class, conversationId())).isNotNull();
        assertThat(reload(waiting).status()).as("기다림을 끝내지 못했으면 카드도 닫지 않는다").isEqualTo(ActionStatus.WAITING);
        assertThat(reload(waiting).handoff().need()).isEqualTo(HandoffNeed.PAYMENT_AUTH);
        assertThat(reload(waiting).handoff().closedAt()).as("닫지 못한 카드가 남았다").isNull();

        reset(appUsers);
        stoppedWork.sweepDeleted();
        background.awaitIdle(Duration.ofSeconds(30));

        assertThat(reload(waiting).handoff().outcome()).isEqualTo(HandoffOutcome.STOPPED);
        assertThat(reload(waiting).status()).isEqualTo(ActionStatus.UNKNOWN);
    }


    @ParameterizedTest(name = "같은 하위 작업의 다른 카드 {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("인증 카드를 닫아 결과를 확인하는 결제는 대화를 지우고 훑어도 기다림으로 남고, 확인이 끝나면 완료가 된다")
    void deletingConversationKeepsPaymentBeingConfirmed(boolean otherCard) throws Exception {
        var waiting = authenticationHanded();
        Long other = otherCard ? otherCardOfSameSubtask(waiting) : null;
        List<Runnable> judging = new ArrayList<>();
        doAnswer(invocation -> judging.add(invocation.getArgument(0))).when(judges).submit(any());
        judgeAs(new PaymentJudgement(PaymentJudgement.Screen.COMPLETED, true, 15900L, 2));
        assertThat(handoffButtons.close(user, conversationId(), waiting.publicId(), HandoffCloseOutcome.DONE))
            .isEqualTo(HandoffCloseResult.CHECKING);

        chat.delete(user, conversationId());
        background.awaitIdle(Duration.ofSeconds(30));
        stoppedWork.sweepDeleted();
        background.awaitIdle(Duration.ofSeconds(30));

        assertThat(reload(waiting).status()).as("확인이 끝날 때까지 결과를 단정하지 않는다").isEqualTo(ActionStatus.WAITING);
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.CHECKING);
        if (otherCard) {
            assertThat(actions.findById(other).orElseThrow().handoff().outcome()).as("다른 카드는 닫는다").isEqualTo(HandoffOutcome.STOPPED);
        }

        judging.forEach(Runnable::run);

        assertThat(reload(waiting).status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.DONE);
    }


    /** 결제를 승인받은 실행을 멈춘 하위 작업의 실행으로 바꾸고, 같은 실행이 띄운 열린 사람 확인 카드를 하나 더 넣는다. */
    private Long otherCardOfSameSubtask(ConnectorAction waiting) {
        String key = "deleted-payment-" + UUID.randomUUID();
        Timestamp at = Timestamp.from(now);
        jdbc.update("insert into delegated_subtask (work_id, seq, create_key, user_id, conversation_id, agent_id, name_text, task_text,"
            + " depends_on, status, queued_at, paused_at, runtime_session_id, correlation_session_id, created_at, updated_at)"
            + " values (?, 0, ?, ?, ?, ?, '구매', '구매 진행', '[]', 'PAUSED', ?, ?, ?, ?, ?, ?)", waiting.id(), key, user.id(), conversationId(),
            waiting.agentId(), at, at, key, key, at, at);
        jdbc.update("update agent_execution set subtask_id = (select id from delegated_subtask where create_key = ?) where id = ?", key,
            waiting.originExecutionId());
        jdbc.update("insert into connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision, passed,"
            + " origin_execution_id, conversation_id, dedupe_key, args_sha256, created_at, handoff_need, handoff_tab, handoff_at)"
            + " values (?, ?, ?, 'example-shop', 'search', 'mcp__example__search', 'READ', 'ALLOWED', true, ?, ?, ?, ?, ?, 'CAPTCHA', 'TAB9', ?)",
            UUID.randomUUID(), user.id(), waiting.agentId(), waiting.originExecutionId(), conversationId(), key, "0".repeat(64), at, at);
        return jdbc.queryForObject("select id from connector_action where dedupe_key = ?", Long.class, key);
    }


    /** 화면을 여니 만료였고, 비서가 읽은 내역 줄에 판정 모델이 이 판정을 답한다. */
    private String openExpiredAndReport(ConnectorAction waiting, String verdict, PaymentOrderReport.Line... lines) {
        judgeAs(new PaymentJudgement(PaymentJudgement.Screen.EXPIRED, false, null, null));
        flows.view(user.id(), conversationId(), waiting.publicId(), true);
        var lookup = flowOf(waiting);
        assertThat(lookup.phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(lookup.lookup().withinResubmit()).isTrue();
        judgeOrdersAs(verdict);
        return flows.report(user.id(), conversationId(), null, lookup.lookup().lookupId(), report(List.of(lines)));
    }


    private PaymentOrderReport.Line ordered(String product, long amount) {
        return new PaymentOrderReport.Line(product, amount, 2, now, null, PaymentOrderReport.Source.ORDERS, "주문접수");
    }


    /** 결제 승인 뒤 본인 확인을 요구받아 인증 넘기기 묶음이 생긴 상태로 만든다. */
    private ConnectorAction authenticationHanded() throws Exception {
        var ready = prepareFinalPurchase();
        waitForPaymentAuthentication();
        var waiting = approveAndWait(ready);
        assertThat(waiting.status()).isEqualTo(ActionStatus.WAITING);
        assertThat(waiting.paymentRootId()).as("승인 줄이 묶음 첫 줄이다").isEqualTo(waiting.id());
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.HANDED);
        return waiting;
    }


    /** 화면을 여니 만료였고, 비서가 읽은 내역에 그 주문이 없었다. */
    private void openExpiredAndFindNothing(ConnectorAction waiting) {
        judgeAs(new PaymentJudgement(PaymentJudgement.Screen.EXPIRED, false, null, null));
        flows.view(user.id(), conversationId(), waiting.publicId(), true);
        var lookup = flowOf(waiting);
        assertThat(lookup.phase()).isEqualTo(PaymentPhase.LOOKUP);
        flows.report(user.id(), conversationId(), null, lookup.lookup().lookupId(), report(List.of()));
    }


    private void judgeAs(PaymentJudgement judgement) {
        doReturn(judgement).when(paymentScreens).judge(any(), any(), any(), any(), any());
    }


    /** 다시 준비가 {@link #SHEET} 을 바꾼 주문서를 읽게 한다. */
    private void reprepareAs(Function<String, String> change) {
        doAnswer(invocation -> {
            JsonNode asked = JSON.readTree((String)invocation.getArgument(3));
            assertThat(asked.path("stage").stringValue()).isEqualTo("READ");
            return CallResult.success(JSON.readTree(change.apply(SHEET)));
        }).when(hermes).prepareOffer(anyString(), anyString(), anyString(), anyString());
    }


    private List<String> sentArgs() {
        var captor = ArgumentCaptor.forClass(ConnectorApprovedExecution.class);
        verify(hermes, atLeastOnce()).executeApproved(anyString(), anyString(), anyString(), captor.capture());
        return captor.getAllValues().stream().map(ConnectorApprovedExecution::argsJson).toList();
    }


    private static PaymentOrderReport report(List<PaymentOrderReport.Line> lines) {
        return PaymentReports.read(true, lines);
    }


    private static PaymentOrderReport.Line paidLine(Instant at) {
        return new PaymentOrderReport.Line("1234567", 15900L, 2, at, null, PaymentOrderReport.Source.PAYMENTS, "결제완료");
    }


    private PaymentFlow flowOf(ConnectorAction approval) {
        return codec.open(actions.findById(approval.paymentRootId()).orElseThrow()).orElseThrow();
    }


    private ConnectorAction reload(ConnectorAction action) {
        return actions.findByPublicId(action.publicId()).orElseThrow();
    }
}
