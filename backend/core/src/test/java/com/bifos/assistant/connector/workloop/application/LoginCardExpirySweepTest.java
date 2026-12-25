package com.bifos.assistant.connector.workloop.application;

import com.bifos.assistant.browser.lock.application.dto.BrowserOwner;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.browser.login.application.CardLoginFinish;
import com.bifos.assistant.browser.login.application.ReloginGate;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.workloop.application.dto.LoginExpiryResult;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.application.HandoffLogins;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.orchestration.subtask.application.Subtasks;
import java.util.function.Function;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

/** 로그인 카드의 수명 정리가 사람 조작과 새 상태를 보존하는지 본다. */
class LoginCardExpirySweepTest {

    private static final Instant NOW = Instant.parse("2026-12-13T00:00:00Z");
    private final ConnectorHandoffRepository handoffs = mock(ConnectorHandoffRepository.class);
    private final WorkLoopExpirations expirations = mock(WorkLoopExpirations.class);
    private final CardLoginFinish finishes = mock(CardLoginFinish.class);
    private final BrowserTurns turns = mock(BrowserTurns.class);
    private final BrowserHumanCharge human = mock(BrowserHumanCharge.class);
    private final BrowserOwnership owners = mock(BrowserOwnership.class);
    private final ReloginGate gate = mock(ReloginGate.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final Subtasks subtasks = mock(Subtasks.class);
    private final ConnectorHandoffs closer = mock(ConnectorHandoffs.class);
    private final HandoffLogins logins = mock(HandoffLogins.class);
    private final LoginCardExpirySweep sweep = new LoginCardExpirySweep(handoffs, expirations, finishes, turns, human, owners, gate,
        transactions, Clock.fixed(NOW, ZoneOffset.UTC), closer, logins, mock(AppUserRepository.class), subtasks, cardKeys());


    @Test
    @DisplayName("로그인 카드를 닫는 사이 작업이 바뀌면 만료를 되돌리고 브라우저를 정리하지 않는다")
    void rollsBackStaleExpiry() {
        ConnectorAction action = action(NOW.minus(LoginCardExpirySweep.LIFETIME));
        when(gate.enterExpiry(browser(action.userId()))).thenReturn(true);
        when(handoffs.expireLogin(anyLong(), anyLong(), any(), any(), any())).thenReturn(1);
        when(expirations.classify(action)).thenReturn(LoginExpiryResult.EXPIRED);
        when(expirations.expire(action, NOW)).thenReturn(LoginExpiryResult.STALE_ACTIVE);
        transactionRunsImmediately();

        assertThat(sweep.expire(action, NOW.minus(LoginCardExpirySweep.LIFETIME))).isFalse();

        verify(finishes, never()).release(action.publicId(), false);
        verify(turns, never()).refresh(browser(action.userId()));
        verify(gate).leaveExpiry(browser(action.userId()));
    }


    @Test
    @DisplayName("10분 동안 조작하지 않은 로그인 카드를 조건부로 닫고 맡긴 일과 브라우저 차례를 함께 정리한다")
    void expiresInactiveLoginCard() {
        ConnectorAction action = action(NOW.minus(LoginCardExpirySweep.LIFETIME));
        when(gate.enterExpiry(browser(action.userId()))).thenReturn(true);
        when(handoffs.expireLogin(anyLong(), anyLong(), any(), any(), any())).thenReturn(1);
        when(expirations.classify(action)).thenReturn(LoginExpiryResult.EXPIRED);
        when(expirations.expire(action, NOW)).thenReturn(LoginExpiryResult.EXPIRED);
        transactionRunsImmediately();

        assertThat(sweep.expire(action, NOW.minus(LoginCardExpirySweep.LIFETIME))).isTrue();

        verify(expirations).expire(action, NOW);
        verify(finishes).release(action.publicId(), false);
        verify(turns).refresh(browser(action.userId()));
    }


    @Test
    @DisplayName("만료로 닫기 전에 진행 기록이 아는 사이트를 카드에 남긴다")
    void keepsSiteBeforeClosing() {
        transactionRunsImmediately();
        ConnectorAction action = action(NOW.minus(LoginCardExpirySweep.LIFETIME));
        UUID card = action.publicId();
        Long owner = action.userId();
        when(gate.enterExpiry(browser(owner))).thenReturn(true);
        when(finishes.site(any(), eq(card))).thenReturn(Optional.of("example.org"));
        when(expirations.classify(action)).thenReturn(LoginExpiryResult.EXPIRED);
        when(expirations.expire(action, NOW)).thenReturn(LoginExpiryResult.EXPIRED);
        when(handoffs.expireLogin(anyLong(), anyLong(), any(), any(), any())).thenReturn(1);

        assertThat(sweep.expire(action, NOW.minus(LoginCardExpirySweep.LIFETIME))).isTrue();

        verify(handoffs).correctLoginSite(card, owner, "example.org");
    }


    @Test
    @DisplayName("만료로 닫을 때 진행 기록에 막힘이 남아 있으면 BLOCKED 로, 아니면 다시 열 수 있게 REOPENABLE 로 닫는다")
    void closesWithReopenState() {
        transactionRunsImmediately();
        for (boolean blocked : new boolean[] {true, false}) {
            ConnectorAction action = action(NOW.minus(LoginCardExpirySweep.LIFETIME));
            UUID card = action.publicId();
            when(gate.enterExpiry(browser(action.userId()))).thenReturn(true);
            when(finishes.siteBlocked(any(), eq(card))).thenReturn(blocked);
            when(expirations.classify(action)).thenReturn(LoginExpiryResult.EXPIRED);
            when(expirations.expire(action, NOW)).thenReturn(LoginExpiryResult.EXPIRED);
            when(handoffs.expireLogin(anyLong(), anyLong(), any(), any(), any())).thenReturn(1);

            assertThat(sweep.expire(action, NOW.minus(LoginCardExpirySweep.LIFETIME))).isTrue();

            verify(handoffs).expireLogin(anyLong(), anyLong(), any(), any(), eq(blocked ? "BLOCKED" : "REOPENABLE"));
        }
    }


    @Test
    @DisplayName("사람이 브라우저를 조작 중이면 기한이 지나도 로그인 카드와 맡긴 일을 닫지 않는다")
    void keepsCardWhileHumanUsesBrowser() {
        ConnectorAction action = action(NOW.minus(LoginCardExpirySweep.LIFETIME));
        when(gate.enterExpiry(browser(action.userId()))).thenReturn(true);
        when(human.read(browser(action.userId()))).thenReturn(new HumanCharge(true, NOW.minusSeconds(900), NOW));

        assertThat(sweep.expire(action, NOW.minus(LoginCardExpirySweep.LIFETIME))).isFalse();

        verify(handoffs, never()).expireLogin(anyLong(), anyLong(), any(), any(), any());
        verifyNoExpirySideEffects();
    }


    @Test
    @DisplayName("승인한 실행이 그 카드의 브라우저를 쓰는 중이면 기한이 지나도 로그인 카드와 맡긴 일을 닫지 않는다")
    void keepsCardWhileApprovedRunUsesBrowser() {
        ConnectorAction action = action(NOW.minus(LoginCardExpirySweep.LIFETIME));
        when(gate.enterExpiry(browser(action.userId()))).thenReturn(true);
        when(human.read(browser(action.userId()))).thenReturn(HumanCharge.NOBODY);
        when(owners.owner(browser(action.userId()))).thenReturn(BrowserOwner.APPROVED);

        assertThat(sweep.expire(action, NOW.minus(LoginCardExpirySweep.LIFETIME))).isFalse();

        verify(handoffs, never()).expireLogin(anyLong(), anyLong(), any(), any(), any());
        verifyNoExpirySideEffects();
    }


    @Test
    @DisplayName("결제 승인 실행을 이어 가는 로그인 카드는 기한이 지나도 닫지 않는다")
    void keepsCardWhilePaymentExecutionRuns() {
        ConnectorAction action = action(NOW.minus(LoginCardExpirySweep.LIFETIME));
        when(gate.enterExpiry(browser(action.userId()))).thenReturn(true);
        when(action.status()).thenReturn(ActionStatus.WAITING);

        assertThat(sweep.expire(action, NOW.minus(LoginCardExpirySweep.LIFETIME))).isFalse();

        verify(handoffs, never()).expireLogin(anyLong(), anyLong(), any(), any(), any());
        verifyNoExpirySideEffects();
    }


    @Test
    @DisplayName("다시 찾기를 누른 일의 로그인 카드는 수명이 남아도 새 검색이 대신한 것으로 닫고, 맡긴 일을 시간 지남으로 끝내지 않는다")
    void retriedCardIsSuperseded() {
        ConnectorAction action = action(NOW.minusSeconds(60));
        when(gate.enterExpiry(browser(action.userId()))).thenReturn(true);
        when(handoffs.closeLogin(anyLong(), anyLong(), any(), any(), any(), any())).thenReturn(1);
        when(expirations.classify(action)).thenReturn(LoginExpiryResult.EXPIRED);
        when(expirations.retried(action)).thenReturn(true);
        transactionRunsImmediately();

        sweep.closeRetried(action);

        verify(closer).finishClosed(action, true, HandoffOutcome.SUPERSEDED);
        verify(expirations, never()).expire(any(), any());
    }


    @Test
    @DisplayName("로그인 값을 내는 중이면 다시 찾기를 눌러도 닫지 않고 다음 점검으로 미룬다")
    void retriedCardWaitsForRunningLogin() {
        ConnectorAction action = action(NOW.minusSeconds(60));
        when(gate.enterExpiry(browser(action.userId()))).thenReturn(false);
        when(expirations.retried(action)).thenReturn(true);

        sweep.closeRetried(action);

        verify(handoffs, never()).closeLogin(anyLong(), anyLong(), any(), any(), any(), any());
        verifyNoExpirySideEffects();
    }


    @Test
    @DisplayName("로그인 값을 내 접힌 카드의 결과를 따라가는 동안에는 다시 찾기를 눌러도 닫지 않고, 카드가 펼쳐진 다음 점검에서 닫는다")
    void retriedCardWaitsForFollowedLogin() {
        ConnectorAction action = action(NOW.minusSeconds(60));
        when(gate.enterExpiry(browser(action.userId()))).thenReturn(true);
        when(handoffs.closeLogin(anyLong(), anyLong(), any(), any(), any(), any())).thenReturn(1);
        when(expirations.classify(action)).thenReturn(LoginExpiryResult.EXPIRED);
        when(expirations.retried(action)).thenReturn(true);
        when(finishes.inProgress(browser(action.userId()), action.publicId())).thenReturn(true);
        transactionRunsImmediately();

        sweep.closeRetried(action);
        verify(handoffs, never()).closeLogin(anyLong(), anyLong(), any(), any(), any(), any());
        verifyNoExpirySideEffects();

        when(finishes.inProgress(browser(action.userId()), action.publicId())).thenReturn(false);
        sweep.closeRetried(action);
        verify(closer).finishClosed(action, true, HandoffOutcome.SUPERSEDED);
    }


    @Test
    @DisplayName("점검하는 사이 로그인이 끝나면 다시 찾기를 눌렀어도 대신한 것으로 닫지 않고, 다음 점검에서 마친 것으로 닫는다")
    void retriedCardFinishedDuringSweepIsKept() {
        ConnectorAction action = action(NOW.minusSeconds(60));
        when(gate.enterExpiry(browser(action.userId()))).thenReturn(true);
        when(expirations.classify(action)).thenReturn(LoginExpiryResult.EXPIRED);
        when(expirations.retried(action)).thenReturn(true);
        when(finishes.loggedIn(browser(action.userId()), action.publicId())).thenReturn(false, true);
        transactionRunsImmediately();

        sweep.closeRetried(action);
        verify(handoffs, never()).closeLogin(anyLong(), anyLong(), any(), any(), any(), any());
        verify(logins, never()).closeFinished(any(), any());

        sweep.closeRetried(action);
        verify(logins).closeFinished(action.publicId(), action.userId());
        verify(handoffs, never()).closeLogin(anyLong(), anyLong(), any(), any(), any(), any());
    }


    @Test
    @DisplayName("로그인을 이미 마친 카드는 다시 찾기를 눌러도 대신하지 않고 마친 것으로 닫는다")
    void retriedCardWithConfirmedLoginFinishes() {
        ConnectorAction action = action(NOW.minusSeconds(60));
        when(gate.enterExpiry(browser(action.userId()))).thenReturn(true);
        when(action.loginDispatch()).thenReturn("CONFIRMED");
        when(expirations.retried(action)).thenReturn(true);

        sweep.closeRetried(action);

        verify(logins).closeFinished(action.publicId(), action.userId());
        verify(handoffs, never()).closeLogin(anyLong(), anyLong(), any(), any(), any(), any());
    }


    private ConnectorAction action(Instant activityAt) {
        ConnectorAction action = mock(ConnectorAction.class);
        when(human.read(browser(7L))).thenReturn(HumanCharge.NOBODY);
        when(action.id()).thenReturn(11L);
        when(action.userId()).thenReturn(7L);
        when(action.publicId()).thenReturn(UUID.randomUUID());
        when(action.loginActivityAt()).thenReturn(activityAt);
        return action;
    }


    private void transactionRunsImmediately() {
        when(subtasks.locked(anyLong(), any())).thenAnswer(call -> call.<Function<Instant, Boolean>>getArgument(1).apply(NOW));
    }


    private void verifyNoExpirySideEffects() {
        verify(expirations, never()).expire(any(), any());
        verify(finishes, never()).release(any(), anyBoolean());
        verify(turns, never()).refresh(any());
    }
}
