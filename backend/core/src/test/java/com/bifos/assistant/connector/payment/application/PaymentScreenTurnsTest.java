package com.bifos.assistant.connector.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.application.HandoffLoginContinuation;
import com.bifos.assistant.connector.offer.application.LastChoiceOffers;
import com.bifos.assistant.connector.payment.application.support.OrderDoubts;
import com.bifos.assistant.connector.payment.application.support.OriginStops;
import com.bifos.assistant.connector.payment.application.support.PaymentLeftScreens;
import com.bifos.assistant.connector.payment.domain.PaymentEntry;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;

/** 만료된 결제 화면을 사람이 보는 동안과 닫은 뒤에 비서의 내역 읽기를 언제 시키는지 본다. */
class PaymentScreenTurnsTest {
    private static final Long OWNER = 7L;
    private static final Long ROOT = 11L;
    private static final UUID CARD = UUID.fromString("00000000-0000-0000-0000-000000000011");
    private static final Long SUBTASK = 40L;
    private static final Long CONVERSATION = 30L;
    private static final Instant NOW = Instant.parse("2026-12-26T03:00:00Z");
    private static final Set<PaymentOrderReport.Source> ORDERS = Set.of(PaymentOrderReport.Source.ORDERS);

    private final BrowserScreens screens = mock(BrowserScreens.class);
    private final ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
    private final PaymentFlowCodec codec = mock(PaymentFlowCodec.class);
    private final SubtaskScheduler subtasks = mock(SubtaskScheduler.class);
    private final HandoffLoginContinuation conversations = mock(HandoffLoginContinuation.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final PaymentFlows flows = mock(PaymentFlows.class);
    private final BackgroundTasks background = mock(BackgroundTasks.class);
    private final ConnectorAction card = mock(ConnectorAction.class);
    private PaymentContinuations continuations;
    private PaymentScreenTurns turns;


    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ObjectProvider<BrowserScreens> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(screens);
        doAnswer(call -> {
            call.<Runnable>getArgument(1).run();
            return null;
        }).when(background).start(anyString(), any());
        when(card.id()).thenReturn(ROOT);
        when(card.userId()).thenReturn(OWNER);
        when(card.paymentRootId()).thenReturn(ROOT);
        when(card.paymentWaitSince()).thenReturn(NOW);
        when(actions.findById(ROOT)).thenReturn(Optional.of(card));
        when(card.publicId()).thenReturn(CARD);
        when(card.productOfferId()).thenReturn(null);
        when(card.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.PAYMENT, "TAB7", NOW));
        when(actions.findByPublicId(CARD)).thenReturn(Optional.of(card));
        when(actions.findByPaymentRootIdOrderByIdAsc(ROOT)).thenReturn(List.of(card));
        AppUser user = mock(AppUser.class);
        when(user.id()).thenReturn(OWNER);
        when(users.findById(OWNER)).thenReturn(Optional.of(user));
        continuations = new PaymentContinuations(actions, codec, mock(LastChoiceOffers.class), mock(OrderDoubts.class), users, conversations, subtasks,
            new ServiceTimeProperties("Asia/Seoul"), mock(BackgroundTasks.class), mock(SubtaskExecutionRepository.class), provider, mock(UserBrowserRepository.class), mock(CardBrowserKeys.class),
            mock(PlatformTransactionManager.class), Clock.fixed(NOW, ZoneOffset.UTC), events, new PaymentLeftScreens(), mock(OriginStops.class));
        turns = new PaymentScreenTurns(screens, actions, codec, flows, continuations, background, new PaymentLeftScreens());
    }


    @Test
    @DisplayName("맡긴 구매의 만료된 화면을 사람이 보고 있으면 내역 읽기를 미루고, 화면을 닫으면 한 번만 시킨다")
    void waitsForSubtaskViewerThenResumesOnce() {
        reading(SUBTASK);
        when(screens.viewing(OWNER, CARD)).thenReturn(true);
        continuations.request(ROOT, ORDERS);
        turns.closed(OWNER, CARD);
        verify(subtasks, never()).requestResume(any(), any());
        assertThat(turns.assistantTurn(card)).isFalse();

        when(screens.viewing(OWNER, CARD)).thenReturn(false);
        turns.closed(OWNER, CARD);
        turns.closed(OWNER, CARD);

        assertThat(turns.assistantTurn(card)).isTrue();
        verify(subtasks, times(1)).requestResume(OWNER, SUBTASK);
    }


    @Test
    @DisplayName("일반 대화의 만료된 화면을 사람이 보고 있으면 내역 읽기를 미루고, 화면을 닫으면 브라우저 주인을 다시 읽게 한 뒤 한 번만 이어 간다")
    void waitsForConversationViewerThenContinuesOnce() {
        reading(null);
        when(screens.viewing(OWNER, CARD)).thenReturn(true);
        continuations.request(ROOT, ORDERS);
        verify(conversations, never()).continueQuietly(any(), any(), any(), anyString(), any(), any());

        when(screens.viewing(OWNER, CARD)).thenReturn(false);
        turns.closed(OWNER, CARD);
        turns.closed(OWNER, CARD);

        verify(events, times(2)).publishEvent(new BrowserOwnerChanged(OWNER));
        verify(conversations, times(1)).continueQuietly(any(), eq(CONVERSATION), any(), anyString(), any(), any());
    }


    @Test
    @DisplayName("만료를 확인했을 때 사람이 이미 화면을 닫았으면 브라우저 주인을 다시 읽게 한 뒤 바로 내역을 읽게 하고, 늦게 온 닫힘 알림으로 또 시키지 않는다")
    void requestsAtOnceWhenNobodyIsViewing() {
        reading(null);

        continuations.request(ROOT, ORDERS);
        InOrder order = inOrder(events, conversations);
        order.verify(events).publishEvent(new BrowserOwnerChanged(OWNER));
        order.verify(conversations).continueQuietly(any(), eq(CONVERSATION), any(), anyString(), any(), any());
        turns.closed(OWNER, CARD);

        verify(conversations, times(1)).continueQuietly(any(), eq(CONVERSATION), any(), anyString(), any(), any());
    }


    @Test
    @DisplayName("브라우저 차례를 다시 읽다가 실패해도 비서에게 결제 내역을 읽으라는 지시는 그대로 보낸다")
    void continuesWhenReadingOwnerFails() {
        reading(null);
        doThrow(new IllegalStateException("차례 읽기 실패")).when(events).publishEvent(any(Object.class));

        continuations.request(ROOT, ORDERS);

        verify(conversations, times(1)).continueQuietly(any(), eq(CONVERSATION), any(), anyString(), any(), any());
    }


    @Test
    @DisplayName("아직 만료되지 않은 결제 화면을 닫으면 비서에게 아무 일도 시키지 않고 카드가 브라우저를 계속 붙든다")
    void leavesActiveSheetToPerson() {
        PaymentFlow handed = PaymentFlow.orderSheet(new PaymentFlow.Scope(SUBTASK, CONVERSATION), NOW, null);
        when(codec.open(card)).thenReturn(Optional.of(handed));

        turns.closed(OWNER, CARD);

        assertThat(turns.assistantTurn(card)).isFalse();
        verify(subtasks, never()).requestResume(any(), any());
        verify(events, never()).publishEvent(any(Object.class));
    }


    @Test
    @DisplayName("비서가 내역을 읽기 시작한 뒤 사람이 화면을 열었다 닫으면, 열 때 내역 읽기를 새로 시작하게 하고 닫을 때 한 번 더 시킨다")
    void readsAgainWhenOpenedAfterRequest() {
        reading(SUBTASK);
        continuations.request(ROOT, ORDERS);
        verify(subtasks, times(1)).requestResume(OWNER, SUBTASK);
        turns.opened(OWNER, CARD);
        when(card.paymentWaitSince()).thenReturn(NOW.plusSeconds(1));

        turns.closed(OWNER, CARD);

        verify(flows).screenOpened(CARD);
        verify(subtasks, times(2)).requestResume(OWNER, SUBTASK);
    }


    @Test
    @DisplayName("일반 대화의 만료된 화면을 보다가 마치면, 화면 닫힘이 마침보다 먼저 오든 늦게 오든 내역 읽기를 한 번만 시킨다")
    void readsOnceWhenFinishedWhileViewing() {
        for (boolean closedFirst : new boolean[] {true, false}) {
            setUp();
            clearInvocations(conversations);
            reading(null);
            when(screens.viewing(OWNER, CARD)).thenReturn(true);
            continuations.request(ROOT, ORDERS);
            when(screens.viewing(OWNER, CARD)).thenReturn(false);
            if (closedFirst) {
                turns.closed(OWNER, CARD);
            }

            finish(NOW.plusSeconds(5));
            turns.closed(OWNER, CARD);

            verify(conversations, times(1)).continueQuietly(any(), eq(CONVERSATION), any(), anyString(), any(), any());
        }
    }


    @Test
    @DisplayName("화면 닫힘이 마침 앞의 기다림을 읽은 채 늦게 끝나도 내역 읽기를 두 번 시키지 않는다")
    void ignoresCloseThatReadOlderWait() {
        reading(null);
        finish(NOW.plusSeconds(5));
        when(card.paymentWaitSince()).thenReturn(NOW);

        continuations.screenClosed(ROOT);

        verify(conversations, times(1)).continueQuietly(any(), eq(CONVERSATION), any(), anyString(), any(), any());
    }


    @Test
    @DisplayName("비서가 이미 내역을 읽고 있을 때 화면을 보지 않던 사람이 마치면 내역 읽기를 다시 시키지 않는다")
    void doesNotReadAgainWhenAlreadyReading() {
        reading(null);
        continuations.request(ROOT, ORDERS);

        finish(NOW.plusSeconds(5));

        verify(conversations, times(1)).continueQuietly(any(), eq(CONVERSATION), any(), anyString(), any(), any());
    }


    @Test
    @DisplayName("비서에게 주문 시각을 되물은 뒤 사람이 결제를 마치면, 앞서 읽은 내역으로 끝내지 않고 내역을 새로 읽게 한다")
    void readsAgainWhenFinishedAfterAskingTime() {
        reading(null);
        continuations.request(ROOT, ORDERS);
        Instant askedAgain = NOW.plusSeconds(3);
        when(card.paymentWaitSince()).thenReturn(NOW.plusSeconds(5));

        continuations.finishedWhileReading(ROOT, askedAgain);

        verify(conversations, times(2)).continueQuietly(any(), eq(CONVERSATION), any(), anyString(), any(), any());
    }


    /** 사람이 카드를 마친 뒤의 상태다. 마침은 기다림 시각을 새로 적고 카드를 닫는다. */
    private void finish(Instant at) {
        when(card.paymentWaitSince()).thenReturn(at);
        ActionHandoff closed = ActionHandoff.open(HandoffNeed.PAYMENT, "TAB7", NOW);
        closed.close(at, HandoffOutcome.DONE);
        when(card.handoff()).thenReturn(closed);
        continuations.finishedWhileReading(ROOT, NOW);
    }


    private void reading(Long subtaskId) {
        PaymentFlow flow = PaymentFlow.orderSheet(new PaymentFlow.Scope(subtaskId, CONVERSATION), NOW, null)
            .lookingUp(new PaymentFlow.Lookup(UUID.randomUUID(), ORDERS, PaymentEntry.OPEN, NOW, false));
        assertThat(flow.phase()).isEqualTo(PaymentPhase.LOOKUP);
        when(codec.open(card)).thenReturn(Optional.of(flow));
    }
}
