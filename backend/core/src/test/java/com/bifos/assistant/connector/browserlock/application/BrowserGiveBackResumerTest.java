package com.bifos.assistant.connector.browserlock.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserTurnSeats;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.lock.application.dto.BrowserTurnHold;
import com.bifos.assistant.browser.lock.application.dto.BrowserGivenBack;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.nextturn.application.NextTurnDispatcher;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseView;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 돌려주기가 닫은 카드의 글을 넣는 길을 본다. 규칙은 {@code docs/features/browser/browser-lock/design.md} 의 「실패와 일관성」 의 돌려주기 부분 실패다. */
class BrowserGiveBackResumerTest {
    private static final BrowserTurnHold HOLD = new BrowserTurnHold("turn:30", 1L, false);

    private static final CurrentUser USER = new CurrentUser(7L, "owner@example.com", "주인", 1L, UserRole.MEMBER);
    private static final String TEXT = "브라우저를 돌려줬어요";

    private final HandoffButtons buttons = mock(HandoffButtons.class);
    private final ConversationRepository conversations = mock(ConversationRepository.class);
    private final ConversationEntry entry = mock(ConversationEntry.class);
    private final PendingMessageService pending = mock(PendingMessageService.class);
    private final NextTurnDispatcher dispatcher = mock(NextTurnDispatcher.class);
    private final ConnectorAction card = mock(ConnectorAction.class);
    private final ConnectorHandoffRepository handoffs = mock(ConnectorHandoffRepository.class);
    private final BrowserTurns turns = mock(BrowserTurns.class);
    private final BrowserTurnSeats seats = mock(BrowserTurnSeats.class);
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final BrowserHumanCharge charge = mock(BrowserHumanCharge.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final BrowserGiveBackResumer resumer = new BrowserGiveBackResumer(handoffs,
        mock(ConnectorBrowserHumanCards.class), buttons, charge, turns, seats,
        executions, users, conversations, entry, pending, dispatcher);


    @BeforeEach
    void setUp() {
        Conversation conversation = mock(Conversation.class);
        when(conversation.id()).thenReturn(3L);
        when(card.conversationId()).thenReturn(3L);
        when(conversations.findById(3L)).thenReturn(Optional.of(conversation));
        when(entry.writable(USER, conversation)).thenReturn(true);
    }


    @Test
    @DisplayName("품질 평가의 실행이 띄운 카드를 돌려주면 이어 가는 글도 평가로 넣어 하루 한도에서 뺀다")
    void keepsEvaluationOfCard() {
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.quotaScope()).thenReturn(QuotaScope.EVALUATION);
        when(card.originExecutionId()).thenReturn(90L);
        when(executions.findById(90L)).thenReturn(Optional.of(origin));

        resumer.send(USER, card, TEXT);

        verify(pending).enqueueCard(USER, 3L, TEXT, 90L, true);
    }


    @Test
    @DisplayName("쓸 수 있는 대화는 글을 대기 메시지로 한 번 넣고 다음 turn 을 연다")
    void enqueuesOnce() {
        resumer.send(USER, card, TEXT);

        verify(pending, times(1)).enqueueCard(USER, 3L, TEXT, 0L, false);
        verify(dispatcher).tryNext(3L);
        verify(buttons, never()).continueAfterGiveBack(any(), any(), anyString());
    }


    @Test
    @DisplayName("대기 메시지를 넣지 못하면 같은 글을 이어 가는 turn 으로 넣는다")
    void enqueueFailureContinuesByTurn() {
        when(pending.enqueueCard(USER, 3L, TEXT, 0L, false)).thenThrow(new IllegalStateException("queue"));

        resumer.send(USER, card, TEXT);

        verify(buttons).continueAfterGiveBack(USER, card, TEXT);
    }


    @Test
    @DisplayName("대기 메시지를 넣은 뒤 다음 turn 을 열지 못해도 글은 대기 줄에 남으므로 다시 넣지 않는다")
    void nextTurnFailureDoesNotSendTwice() {
        doThrow(new IllegalStateException("busy")).when(dispatcher).tryNext(anyLong());

        resumer.send(USER, card, TEXT);

        verify(pending, times(1)).enqueueCard(USER, 3L, TEXT, 0L, false);
        verify(buttons, never()).continueAfterGiveBack(any(), any(), anyString());
    }


    @Test
    @DisplayName("띠의 다 했어요가 카드를 닫다 실패하면 성공처럼 답하지 않고 오류를 그대로 던지며, 그 일의 돌려주는 중 표시를 풀고 차례 줄을 다시 본다")
    void finishFailureIsNotSuccess() {
        UUID handoffId = UUID.randomUUID();
        ActionHandoff handoff = mock(ActionHandoff.class);
        when(handoff.need()).thenReturn(HandoffNeed.PAYMENT);
        when(card.handoff()).thenReturn(handoff);
        when(card.userId()).thenReturn(USER.id());
        when(handoffs.findByPublicId(handoffId)).thenReturn(Optional.of(card));
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.userId()).thenReturn(USER.id());
        when(origin.subtaskId()).thenReturn(null);
        when(origin.treeRootId()).thenReturn(30L);
        when(card.originExecutionId()).thenReturn(31L);
        when(executions.findById(31L)).thenReturn(Optional.of(origin));
        when(buttons.finishFromBand(USER, card)).thenThrow(new IllegalStateException("close"));

        assertThatThrownBy(() -> resumer.finish(USER, handoffId)).isInstanceOf(IllegalStateException.class);
        verify(seats).notResumed(USER.id(), "turn:30");
        verify(turns).refresh(USER.id());
    }


    @Test
    @DisplayName("돌려주기가 카드를 닫았어도 글을 넣지도 이어 가는 답을 열지도 못했으면 이어 간 것으로 세지 않고 돌려주는 중 표시를 푼다")
    void unsentCardReleasesSeat() {
        UUID handoffId = givenBackCard();
        when(pending.enqueueCard(any(), anyLong(), anyString(), anyLong(), anyBoolean())).thenThrow(new IllegalStateException("deleted"));
        when(buttons.continueAfterGiveBack(any(), any(), anyString())).thenThrow(new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "deleted"));

        resumer.onGivenBack(new BrowserGivenBack(USER.id(), null, handoffId, Set.of("turn:30")));

        verify(turns).release(USER.id(), HOLD);
        verify(seats).notResumed(USER.id(), "turn:30");
        verify(turns).refresh(USER.id());
    }


    @Test
    @DisplayName("다른 쪽이 먼저 카드를 닫아 열린 카드가 없거나 이미 닫혔다는 답을 받으면 이어 가지 않은 자리로 알린다")
    void closedCardReleasesSeat() {
        resumerGivesBackNoCard();
        verify(seats).notResumed(USER.id(), "turn:30");

        UUID handoffId = givenBackCard();
        when(buttons.closeForGiveBack(any(), any())).thenReturn(HandoffCloseView.of(HandoffCloseResult.ALREADY_CLOSED));
        resumer.onGivenBack(new BrowserGivenBack(USER.id(), null, handoffId, Set.of("turn:30")));
        when(buttons.finishFromBand(USER, card)).thenReturn(HandoffCloseView.of(HandoffCloseResult.ALREADY_CLOSED));
        resumer.finish(USER, handoffId);

        verify(seats, times(3)).notResumed(USER.id(), "turn:30");
        verify(turns, never()).release(anyLong(), any());
        verify(turns, times(3)).refresh(USER.id());
    }


    private void resumerGivesBackNoCard() {
        when(charge.read(USER.id())).thenReturn(HumanCharge.NOBODY);
        resumer.onGivenBack(new BrowserGivenBack(USER.id(), null, null, Set.of("turn:30")));
    }


    @Test
    @DisplayName("돌려주기가 글을 넣었거나, 넣지 못해 이어 가는 답을 열었으면 돌려주는 중 표시를 남겨 그 답이 차례를 받게 한다")
    void sentCardKeepsSeat() {
        UUID handoffId = givenBackCard();
        BrowserGivenBack event = new BrowserGivenBack(USER.id(), null, handoffId, Set.of("turn:30"));

        resumer.onGivenBack(event);
        verify(turns, never()).release(anyLong(), any());
        when(pending.enqueueCard(any(), anyLong(), anyString(), anyLong(), anyBoolean())).thenThrow(new IllegalStateException("queue"));
        when(buttons.continueAfterGiveBack(any(), any(), anyString())).thenReturn(true);
        resumer.onGivenBack(event);

        verify(turns).release(USER.id(), HOLD);
        verify(seats, never()).notResumed(anyLong(), anyString());
        verify(turns, times(2)).refresh(USER.id());
    }


    @Test
    @DisplayName("띠의 다 했어요도 카드를 닫은 뒤 글을 넣지 못하면 오류로 답하고 돌려주는 중 표시를 푼다")
    void finishReleasesSeatWhenUnsent() {
        UUID handoffId = givenBackCard();
        when(buttons.finishFromBand(USER, card)).thenReturn(HandoffCloseView.of(HandoffCloseResult.CONTINUE));
        when(pending.enqueueCard(any(), anyLong(), anyString(), anyLong(), anyBoolean())).thenThrow(new IllegalStateException("deleted"));
        when(buttons.continueAfterGiveBack(any(), any(), anyString())).thenThrow(new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "deleted"));

        assertThatThrownBy(() -> resumer.finish(USER, handoffId)).isInstanceOf(ApiException.class);
        verify(turns).release(USER.id(), HOLD);
        verify(seats).notResumed(USER.id(), "turn:30");
    }


    /** 돌려주면 닫히고 글을 넣어야 이어지는 카드다. 그 일의 열쇠는 {@code turn:30} 이다. */
    private UUID givenBackCard() {
        UUID handoffId = UUID.randomUUID();
        ActionHandoff handoff = mock(ActionHandoff.class);
        when(handoff.need()).thenReturn(HandoffNeed.HUMAN_BROWSER);
        when(card.handoff()).thenReturn(handoff);
        when(card.userId()).thenReturn(USER.id());
        when(card.originExecutionId()).thenReturn(31L);
        when(handoffs.findByPublicId(handoffId)).thenReturn(Optional.of(card));
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.userId()).thenReturn(USER.id());
        when(origin.subtaskId()).thenReturn(null);
        when(origin.treeRootId()).thenReturn(30L);
        when(executions.findById(31L)).thenReturn(Optional.of(origin));
        when(charge.read(USER.id())).thenReturn(HumanCharge.NOBODY);
        when(turns.resumeNote(anyLong(), any())).thenReturn(Optional.empty());
        when(turns.holdUntilUsed(USER.id(), "turn:30")).thenReturn(Optional.of(HOLD));
        AppUser owner = mock(AppUser.class);
        when(owner.id()).thenReturn(USER.id());
        when(owner.email()).thenReturn(USER.email());
        when(owner.displayName()).thenReturn(USER.displayName());
        when(owner.groupId()).thenReturn(USER.groupId());
        when(owner.role()).thenReturn(USER.role());
        when(users.findById(USER.id())).thenReturn(Optional.of(owner));
        when(buttons.closeForGiveBack(any(), any())).thenReturn(HandoffCloseView.of(HandoffCloseResult.CONTINUE));
        return handoffId;
    }
}
