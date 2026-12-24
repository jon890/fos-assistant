package com.bifos.assistant.connector.workloop.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.application.HandoffLoginContinuation;
import com.bifos.assistant.connector.handoff.application.LoginReopens;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.handoff.application.dto.LoginContinuationRequest;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.connector.offer.application.dto.PreparationHandoff;
import com.bifos.assistant.orchestration.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.application.Subtasks;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

/** 다시 열기를 누른 뒤 이어 가지 못했을 때 카드를 되돌리는지 본다. 저장소와 이어 가기는 대역이다. */
@DisplayName("로그인 카드 다시 열기의 실패 복구")
class LoginCardReopensTest {

    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private static final Long CONVERSATION = 40L;
    private static final Long CARD = 90L;
    private static final UUID HANDOFF = UUID.randomUUID();

    private final ConnectorHandoffRepository handoffs = mock(ConnectorHandoffRepository.class);
    private final LoginReopens states = mock(LoginReopens.class);
    private final HandoffLoginContinuation continuation = mock(HandoffLoginContinuation.class);
    private final Subtasks subtasks = mock(Subtasks.class);
    private final SubtaskScheduler scheduler = mock(SubtaskScheduler.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final SubtaskOfferWaits preparations = mock(SubtaskOfferWaits.class);
    private final LoginCardReopens reopens = new LoginCardReopens(handoffs, mock(ConnectorHandoffs.class), states, continuation, subtasks, scheduler,
        transactions, preparations);
    private final ConnectorAction card = mock(ConnectorAction.class);


    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ActionHandoff handoff = mock(ActionHandoff.class);
        when(handoff.need()).thenReturn(HandoffNeed.LOGIN);
        when(handoff.outcome()).thenReturn(HandoffOutcome.LOGIN_EXPIRED);
        when(card.id()).thenReturn(CARD);
        when(card.publicId()).thenReturn(HANDOFF);
        when(card.userId()).thenReturn(OWNER.id());
        when(card.conversationId()).thenReturn(CONVERSATION);
        when(card.handoff()).thenReturn(handoff);
        when(card.loginDispatch()).thenReturn("REOPENABLE");
        when(handoffs.findByPublicId(HANDOFF)).thenReturn(Optional.of(card));
        when(handoffs.moveReopen(anyLong(), anyString(), anyString())).thenReturn(1);
        when(states.rows(card)).thenReturn(List.of());
        when(subtasks.locked(anyLong(), any())).thenAnswer(call -> ((Function<Instant, Object>)call.getArgument(1)).apply(Instant.EPOCH));
        when(transactions.execute(any())).thenAnswer(call -> ((TransactionCallback<Object>)call.getArgument(0)).doInTransaction(
            mock(TransactionStatus.class)));
    }


    @Test
    @DisplayName("비서의 카드를 여는 중으로 바꾼 뒤 하위 작업의 차례를 정하다 실패해도 여는 중으로 남지 않고 다시 누를 수 있다")
    void givesBackWhenSchedulingFails() {
        doThrow(new IllegalStateException("db")).when(scheduler).schedule(OWNER.id());

        assertThatThrownBy(() -> reopens.reopen(OWNER, CONVERSATION, HANDOFF)).isInstanceOf(IllegalStateException.class);

        verify(handoffs).moveReopen(CARD, "REOPENABLE", "REOPENING");
        verify(handoffs).moveReopen(CARD, "REOPENING", "REOPENABLE");
        verify(continuation, never()).resumeWhenIdle(any(), any());
    }


    @Test
    @DisplayName("대화를 이어 가지 못하면 카드를 다시 누를 수 있게 되돌린다")
    void givesBackWhenContinuationFails() {
        doThrow(new IllegalStateException("busy")).when(continuation).resumeWhenIdle(any(), any());

        assertThatThrownBy(() -> reopens.reopen(OWNER, CONVERSATION, HANDOFF)).isInstanceOf(IllegalStateException.class);

        verify(handoffs).moveReopen(CARD, "REOPENING", "REOPENABLE");
    }


    @Test
    @DisplayName("구매 준비가 낸 카드를 다시 열면 비서가 상품 카드 번호로 준비를 이어 가라는 글을 받고, 상품을 고른 지 30분이 지났으면 다시 고르라는 글을 받는다")
    void tellsAssistantHowToContinuePreparation() {
        UUID offer = UUID.randomUUID();
        when(preparations.preparationOf(OWNER.id(), CARD)).thenReturn(Optional.of(new PreparationHandoff(offer, true, null)),
            Optional.of(new PreparationHandoff(offer, false, null)));

        reopens.reopen(OWNER, CONVERSATION, HANDOFF);
        reopens.reopen(OWNER, CONVERSATION, HANDOFF);

        var sent = ArgumentCaptor.forClass(LoginContinuationRequest.class);
        verify(continuation, times(2)).resumeWhenIdle(sent.capture(), any());
        assertThat(sent.getAllValues().getFirst().text()).contains("상품 카드 " + offer).contains("approval_resume").doesNotContain("browser_login_needed");
        assertThat(sent.getAllValues().getLast().text()).contains("30분이 지나").contains("prepare_offer").doesNotContain("approval_resume");
    }


    @Test
    @DisplayName("앞선 요청이 이미 여는 중인 카드를 다시 누르면 그 상태를 건드리지 않는다")
    void leavesOtherRequestAlone() {
        when(card.loginDispatch()).thenReturn("REOPENING");

        reopens.reopen(OWNER, CONVERSATION, HANDOFF);

        verify(handoffs, never()).moveReopen(anyLong(), anyString(), anyString());
        verify(scheduler, never()).schedule(anyLong());
    }
}
