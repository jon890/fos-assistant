package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.PageActScreen;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.payment.application.PaymentContinuations;
import com.bifos.assistant.connector.payment.application.PaymentFlows;
import com.bifos.assistant.connector.payment.application.PaymentJudgeExecutor;
import com.bifos.assistant.connector.payment.application.PaymentScreens;
import com.bifos.assistant.connector.payment.application.PaymentStartupSweep;
import com.bifos.assistant.connector.payment.application.PaymentWaitLimits;
import com.bifos.assistant.connector.payment.domain.PaymentEntry;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.port.InterruptibleWork;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 기다리는 결제 묶음의 시간 제한(REQ1, REQ2, REQ3 의 끝까지 닫힘), 기동 정리, 배포 받지 않기와 끊길 일 세기를 돌려 본다. 화면 판단은 대역이고 결제 단추는 누르지
 * 않는다.
 */
class PaymentWaitLimitsTest extends ProductOfferTestBase {
    private static final Duration LIMIT = Duration.ofMinutes(10);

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
    PaymentWaitLimits limits;
    @Autowired
    PaymentStartupSweep sweep;
    @Autowired
    DeployIntake intake;
    @Autowired
    List<InterruptibleWork> works;
    @Autowired
    BrowserPageActs pageActs;


    @BeforeEach
    void runInline() {
        doAnswer(invocation -> {
            ((Runnable)invocation.getArgument(0)).run();
            return true;
        }).when(judges).submit(any());
        doNothing().when(continuations).request(any(), any());
    }


    @Test
    @DisplayName("내역 읽기를 기다린 지 10분이 지나면 결과 모름으로 닫고, 10분 전에는 닫지 않는다")
    void closesLookupAfterLimit() throws Exception {
        var waiting = authenticationHanded();
        force(waiting, flowOf(waiting).lookingUp(lookup()), now);

        limits.closeOverdue(now.plus(LIMIT).minusSeconds(1));
        assertThat(flowOf(waiting).phase()).as("10분 전에는 그대로다").isEqualTo(PaymentPhase.LOOKUP);

        limits.closeOverdue(now.plus(LIMIT).plusSeconds(1));
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(reload(waiting).paymentWaitSince()).as("기다리는 상태를 나가면 기다림 시각을 비운다").isNull();
    }


    @Test
    @DisplayName("카드가 붙기 전 새 승인 카드를 기다린 지 10분이 지나면 결과 모름으로 닫는다")
    void closesReapprovingBeforeCardAfterLimit() throws Exception {
        var waiting = authenticationHanded();
        force(waiting, flowOf(waiting).reapproving(), now);

        limits.closeOverdue(now.plus(LIMIT).plusSeconds(1));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.UNKNOWN);
    }


    @Test
    @DisplayName("카드가 붙은 묶음은 카드 만료 뒤 10분이 지나야 닫고, 승인 줄이 없으면 그만둠으로 닫는다")
    void stopsCardAttachedReapprovingAfterExpiryPlusLimit() throws Exception {
        var waiting = authenticationHanded();
        Instant expiry = now.plus(Duration.ofMinutes(30));
        force(waiting, flowOf(waiting).reapproving().cardAttached(), expiry);

        limits.closeOverdue(now.plus(LIMIT).plusSeconds(1));
        assertThat(flowOf(waiting).phase()).as("카드 만료 전에는 닫지 않는다").isEqualTo(PaymentPhase.REAPPROVING);

        limits.closeOverdue(expiry.plus(LIMIT).plusSeconds(1));
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.STOPPED);
    }


    @Test
    @DisplayName("카드가 붙은 묶음의 승인 줄이 아직 결제 중이면 시간 제한이 지나도 닫지 않는다")
    void keepsCardAttachedReapprovingWhileApprovalExecutes() throws Exception {
        var waiting = authenticationHanded();
        Instant expiry = now.plus(Duration.ofMinutes(30));
        force(waiting, flowOf(waiting).reapproving().cardAttached().attempt(waiting.id()), expiry);
        jdbc.update("update connector_action set status = 'EXECUTING' where id = ?", waiting.id());

        limits.closeOverdue(expiry.plus(LIMIT).plusSeconds(1));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.REAPPROVING);
    }


    @Test
    @DisplayName("서버가 쥔 화면 판단과 다시 누르기는 시간 제한 일정이 건너뛴다")
    void skipsServerHeldChecks() throws Exception {
        var waiting = authenticationHanded();
        force(waiting, flowOf(waiting).checking(PaymentEntry.FINISH), now);
        limits.closeOverdue(now.plus(LIMIT).plusSeconds(1));
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.CHECKING);

        force(waiting, flowOf(waiting).retrying(PaymentPhase.RESUBMITTING), now);
        limits.closeOverdue(now.plus(LIMIT).plusSeconds(1));
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.RESUBMITTING);
    }


    @Test
    @DisplayName("기다리는 상태를 이미 나간 묶음은 시간 제한 일정이 고르지 않는다")
    void ignoresFlowsThatLeftWaiting() throws Exception {
        var waiting = authenticationHanded();
        force(waiting, flowOf(waiting).withPhase(PaymentPhase.DONE), null);

        limits.closeOverdue(now.plus(LIMIT).plusSeconds(1));

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.DONE);
    }


    @Test
    @DisplayName("기동 정리는 열기에서 시작한 판단을 넘긴 상태로 돌리고 나머지 남은 확인은 결과 모름으로 닫으며 결제 단추를 다시 누르지 않는다")
    void startupSweepFollowsTable() throws Exception {
        var waiting = authenticationHanded();

        force(waiting, flowOf(waiting).checking(PaymentEntry.OPEN), now);
        sweep.sweep();
        assertThat(flowOf(waiting).phase()).as("열기에서 시작한 판단").isEqualTo(PaymentPhase.HANDED);

        force(waiting, flowOf(waiting).checking(PaymentEntry.FINISH), now);
        sweep.sweep();
        assertThat(flowOf(waiting).phase()).as("마침 단추 뒤 판단").isEqualTo(PaymentPhase.UNKNOWN);

        for (PaymentFlow left : List.of(flowOf(waiting).withPhase(PaymentPhase.WRAPPING), flowOf(waiting).lookingUp(lookup()),
            flowOf(waiting).retrying(PaymentPhase.REOPENING), flowOf(waiting).retrying(PaymentPhase.RESUBMITTING))) {
            force(waiting, left, now);
            sweep.sweep();
            assertThat(flowOf(waiting).phase()).as(left.phase().name()).isEqualTo(PaymentPhase.UNKNOWN);
        }

        force(waiting, flowOf(waiting).reapproving(), now);
        sweep.sweep();
        assertThat(flowOf(waiting).phase()).as("새 승인 카드 기다림은 시간 제한이 맡는다").isEqualTo(PaymentPhase.REAPPROVING);
        verify(pageActs, never()).act(any(), any(PageActScreen.class), anyString(), anyList(), anyBoolean(), any(PageActLog.class));
    }


    @Test
    @DisplayName("배포가 끊길 일이 없다고 답한 뒤 화면을 열면 판단하지 않고 넘긴 상태로 둔다")
    void viewDoesNotJudgeAfterDrain() throws Exception {
        var waiting = authenticationHanded();
        intake.pause(true);

        flows.view(user.id(), conversationId(), waiting.publicId(), true);

        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.HANDED);
        verify(paymentScreens, never()).judge(any(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("배포가 끊길 일이 없다고 답한 뒤 결제 마침 단추는 카드를 닫지 않고 서비스 갱신 중으로 거절한다")
    void finishRefusedAfterDrain() throws Exception {
        var waiting = authenticationHanded();
        intake.pause(true);

        assertThatThrownBy(() -> handoffButtons.close(user, conversationId(), waiting.publicId(), HandoffCloseOutcome.DONE))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.SERVICE_UPDATING));

        assertThat(reload(waiting).handoff().closedAt()).as("카드가 남는다").isNull();
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.HANDED);
    }


    @Test
    @DisplayName("판단 실행기에서 돌거나 차례를 기다리는 결제 확인을 끊길 일로 센다")
    void countsRunningChecksAsInterruptible() throws Exception {
        doCallRealMethod().when(judges).submit(any());
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        judges.submit(() -> {
            started.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
        assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();

        assertThat(paymentChecks()).isEqualTo(1);

        release.countDown();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (paymentChecks() > 0 && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertThat(paymentChecks()).as("판단이 끝나면 세지 않는다").isZero();
    }


    private int paymentChecks() {
        return works.stream().mapToInt(work -> work.count().getOrDefault("PAYMENT_CHECKS", 0)).sum();
    }


    private ConnectorAction authenticationHanded() throws Exception {
        var ready = prepareFinalPurchase();
        waitForPaymentAuthentication();
        var waiting = approveAndWait(ready);
        assertThat(flowOf(waiting).phase()).isEqualTo(PaymentPhase.HANDED);
        return waiting;
    }


    /** 묶음을 그 상태와 기다림 시각으로 둔다. 공개 진입점으로 만들기 어려운 끊긴 상태를 흉내 낸다. */
    private void force(ConnectorAction waiting, PaymentFlow flow, Instant since) {
        tx().executeWithoutResult(status -> {
            ConnectorAction first = actions.findById(reload(waiting).paymentRootId()).orElseThrow();
            codec.seal(first, flow, since);
            actions.saveAndFlush(first);
        });
    }


    private PaymentFlow.Lookup lookup() {
        return new PaymentFlow.Lookup(UUID.randomUUID(), EnumSet.of(PaymentOrderReport.Source.ORDERS), PaymentEntry.FINISH, now, false);
    }


    private PaymentFlow flowOf(ConnectorAction row) {
        return codec.open(actions.findById(reload(row).paymentRootId()).orElseThrow()).orElseThrow();
    }


    private ConnectorAction reload(ConnectorAction action) {
        return actions.findByPublicId(action.publicId()).orElseThrow();
    }
}
