package com.bifos.assistant.chat.nextturn.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.type.PendingJudgment;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.repository.RunningDelegationQueries;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 답은 두고 맡긴 일 하나만 그만둔 글의 행과 그 기록을 함께 남기는지 본다. */
class SteerLedgerWorkStopTest {

    private static final Long ROOM = 2L;
    private static final Long ROOT = 30L;
    private static final Instant NOW = Instant.parse("2026-12-26T00:00:00Z");
    private final PendingMessageStore store = mock(PendingMessageStore.class);
    private final ChatMessageRepository messages = mock(ChatMessageRepository.class);
    private final ConversationEventHub hub = mock(ConversationEventHub.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final ExecutionQuestions questions = mock(ExecutionQuestions.class);
    private final Conversation conversation = mock(Conversation.class);
    private final PendingMessages queue = judging();
    private final PendingMessage item = queue.items().getFirst();
    private final SteerLedger ledger = new SteerLedger(store, messages, mock(ConversationRepository.class), hub, new TransactionTemplate(transactions),
        Clock.fixed(NOW, ZoneOffset.UTC), mock(RunningDelegationQueries.class), mock(UnattendedOrigins.class), executions, questions);


    private static PendingMessages judging() {
        PendingMessages added = PendingMessages.EMPTY.append("가계부는 그만해", NOW);
        return added.withJudgment(added.items().getFirst().id(), PendingJudgment.JUDGING, ROOT, NOW);
    }


    @BeforeEach
    void setUp() {
        when(conversation.id()).thenReturn(ROOM);
        when(conversation.publicId()).thenReturn(new UUID(0, 2));
        when(store.change(eq(ROOM), any())).thenAnswer(call -> call.<UnaryOperator<PendingMessages>>getArgument(1).apply(queue));
        ChatMessage saved = mock(ChatMessage.class);
        when(saved.id()).thenReturn(52L);
        when(saved.steerState()).thenReturn(SteerState.STOPPED);
        when(messages.save(any())).thenReturn(saved);
    }


    @Test
    @DisplayName("맡긴 일만 그만둔 글의 행과 기록을 한 트랜잭션에 저장하고, 끊긴 실행을 정리하는 쪽처럼 실행 줄을 대화 줄보다 먼저 잠근다")
    void savesRowAndRecordTogether() {
        assertThat(ledger.recordWorkStopped(conversation, item, 1L, current -> true)).contains(SteerState.STOPPED);

        var order = inOrder(transactions, executions, store, messages, questions, hub);
        order.verify(transactions).getTransaction(any());
        order.verify(executions).lockById(ROOT);
        order.verify(store).change(eq(ROOM), any());
        order.verify(messages).save(any());
        order.verify(questions).stoppedWork(ROOT, 52L);
        order.verify(transactions).commit(any());
        order.verify(hub, times(2)).publish(eq(ROOM), any());
    }


    @Test
    @DisplayName("맡긴 일만 그만둔 글이라고 적지 못하면 행도 되돌리고 화면에 알리지 않으며 예외를 올린다")
    void rollsBackRowWhenRecordFails() {
        doThrow(new IllegalStateException("db")).when(questions).stoppedWork(ROOT, 52L);

        assertThatThrownBy(() -> ledger.recordWorkStopped(conversation, item, 1L, current -> true)).isInstanceOf(IllegalStateException.class);

        verify(transactions).rollback(any());
        verify(transactions, never()).commit(any());
        verifyNoInteractions(hub);
    }


    @Test
    @DisplayName("판단하는 사이 그 글이 바뀌었으면 행도 기록도 남기지 않는다")
    void changedMessageIsNotRecorded() {
        assertThat(ledger.recordWorkStopped(conversation, item, 1L, current -> false)).isEmpty();

        verify(messages, never()).save(any());
        verifyNoInteractions(questions, hub);
    }
}
