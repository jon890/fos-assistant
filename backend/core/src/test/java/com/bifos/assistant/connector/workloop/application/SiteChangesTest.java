package com.bifos.assistant.connector.workloop.application;

import static org.assertj.core.api.Assertions.assertThat;

import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import com.bifos.assistant.connector.workloop.application.dto.SiteChangeAnswer;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.browser.login.application.ReloginGate;
import com.bifos.assistant.chat.conversation.application.CardPlaceMessages;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.config.WorkLoopSettings;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.connector.workloop.infra.SiteChangeRepository;
import com.bifos.assistant.connector.workloop.application.dto.SiteChangeView;
import com.bifos.assistant.orchestration.application.Subtasks;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.application.ExecutionAgentQuery;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SiteChangesTest {
    private static final Instant DEADLINE = Instant.parse("2026-12-13T01:00:00Z");


    @Test
    @DisplayName("사이트 변경은 하루가 되는 순간부터 선택할 수 없다")
    void expiresAtDeadline() {
        assertThat(SiteChanges.state(null, DEADLINE, DEADLINE.minusNanos(1))).isEqualTo("OPEN");
        assertThat(SiteChanges.state(null, DEADLINE, DEADLINE)).isEqualTo("EXPIRED");
    }


    @Test
    @DisplayName("선택한 카드와 새 확인으로 대체한 카드는 기한이 지난 뒤에도 접수 결과를 유지한다")
    void decisionOutlivesDeadline() {
        assertThat(SiteChanges.state(new SiteChangeAnswer("KEEP", null), DEADLINE, DEADLINE)).isEqualTo("ANSWERED");
        assertThat(SiteChanges.state(new SiteChangeAnswer(null, UUID.randomUUID()), DEADLINE, DEADLINE)).isEqualTo("SUPERSEDED");
    }


    @Test
    @DisplayName("사이트 변경 카드가 여럿이어도 실행을 한 번만 읽어 하위 실행의 카드는 루트의 답에, 실행 줄이 없는 카드는 띄운 실행에 놓는다")
    @SuppressWarnings("unchecked")
    void placesAllCardsWithOneRead() {
        var cards = mock(SiteChangeRepository.class);
        var runs = mock(AgentExecutionRepository.class);
        var service = new SiteChanges(mock(ConnectorActionRepository.class), cards, mock(ConnectorActionBodies.class),
            mock(ConnectorHandoffs.class), mock(AppUserRepository.class), runs, mock(ConversationAccess.class),
            new CardPlaceMessages(mock(ChatMessageRepository.class), runs, new ExecutionAgentQuery(runs)), mock(ConversationEntry.class),
            mock(ObjectProvider.class), mock(TransactionTemplate.class),
            LiveProperties.fixed(WorkLoopSettings.class, new WorkLoopSettings(false)), Clock.systemUTC(), mock(UserBrowserRepository.class), cardKeys(),
            new ReloginGate(), mock(Subtasks.class));
        var user = mock(CurrentUser.class);
        when(user.id()).thenReturn(7L);
        var found = List.of(card(5L), card(6L), card(9L));
        when(cards.cards(7L, 4L)).thenReturn(found);
        var root = run(5L, 5L);
        var child = run(6L, 5L);
        when(runs.findAllById(List.of(5L, 6L, 9L))).thenReturn(List.of(root, child));

        assertThat(service.list(user, 4L)).extracting(SiteChangeView::originExecutionId).containsExactly(5L, 5L, 9L);
        verify(runs).findAllById(any());
        verify(runs, never()).findById(any());
    }


    private static ConnectorAction card(Long origin) {
        var card = mock(ConnectorAction.class);
        when(card.userId()).thenReturn(7L);
        when(card.originExecutionId()).thenReturn(origin);
        when(card.expiresAt()).thenReturn(DEADLINE);
        when(card.argsJson()).thenReturn("""
            {"site":"example.org","tabId":"TAB","guide":null,"browserId":1,"startedAt":"2026-12-13T00:00:00Z","targets":[]}
            """);
        return card;
    }


    private static AgentExecution run(Long id, Long root) {
        var run = mock(AgentExecution.class);
        when(run.id()).thenReturn(id);
        when(run.userId()).thenReturn(7L);
        when(run.treeRootId()).thenReturn(root);
        return run;
    }


    @Test
    @DisplayName("재기동 때 시작한 로그인은 이미 저장한 시도를 찾고 외부 요청은 다시 보내지 않는다")
    @SuppressWarnings("unchecked")
    void interruptedLoginDoesNotResubmit() {
        var cards = mock(SiteChangeRepository.class);
        var users = mock(AppUserRepository.class);
        var runs = mock(AgentExecutionRepository.class);
        var requests = mock(WorkLoopLoginRequests.class);
        ObjectProvider<WorkLoopLoginRequests> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(requests);
        var transactions = mock(TransactionTemplate.class);
        doAnswer(call -> {
            call.<Consumer<TransactionStatus>>getArgument(0).accept(mock(TransactionStatus.class));
            return null;
        }).when(transactions).executeWithoutResult(any());
        var service = new SiteChanges(mock(ConnectorActionRepository.class), cards, mock(ConnectorActionBodies.class),
            mock(ConnectorHandoffs.class), users, runs, mock(ConversationAccess.class), mock(CardPlaceMessages.class), mock(ConversationEntry.class),
            provider, transactions, LiveProperties.fixed(WorkLoopSettings.class, new WorkLoopSettings(false)), Clock.systemUTC(), mock(UserBrowserRepository.class), cardKeys(),
            new ReloginGate(), mock(Subtasks.class));
        var card = mock(ConnectorAction.class);
        when(card.id()).thenReturn(12L);
        when(card.userId()).thenReturn(7L);
        when(card.originExecutionId()).thenReturn(5L);
        when(card.conversationId()).thenReturn(4L);
        when(card.argsJson()).thenReturn("""
            {"site":"example.org","tabId":"TAB","guide":null,"browserId":1,"startedAt":"2026-12-13T00:00:00Z","targets":[]}
            """);
        var owner = mock(AppUser.class);
        when(owner.id()).thenReturn(7L);
        when(users.findById(7L)).thenReturn(Optional.of(owner));
        var origin = mock(AgentExecution.class);
        when(origin.userId()).thenReturn(7L);
        when(origin.conversationId()).thenReturn(4L);
        when(runs.findById(5L)).thenReturn(Optional.of(origin));
        when(cards.dispatches(eq("CLAIMED"), eq(0L), any())).thenReturn(List.of(card));
        when(requests.alreadyRequested(any(), eq(origin), any())).thenReturn(true, false);

        service.afterStart();
        verify(cards).transition(12L, 7L, "CLAIMED", "DONE");
        service.afterStart();
        verify(cards).transition(12L, 7L, "CLAIMED", "RETRY_REQUEST");
        verify(requests, never()).resume(any(), any(), any());
    }
}
