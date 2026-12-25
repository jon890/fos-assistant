package com.bifos.assistant.connector.approval.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ActionWaiting;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.testsupport.TestExecutions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

/** 사용자가 멈춤 카드 대신 대화로 답했을 때 이어 가기 전에 그 카드를 닫아 사람 차지를 푸는지 본다. 규칙은 browser-lock 설계의 「승인한 실행의 줄 서기」 다. */
class ConnectorAnsweredStuckCardsTest {
    private static final Long OWNER = 7L;
    private static final Long CONVERSATION = 40L;
    private static final Instant SHOWN = Instant.parse("2026-12-08T00:00:00Z");

    private final ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
    private final ChatMessageRepository messages = mock(ChatMessageRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final ConnectorAnsweredStuckCards cards = new ConnectorAnsweredStuckCards(actions, messages, transactions(), events,
        Clock.fixed(SHOWN.plusSeconds(60), ZoneOffset.UTC));


    @Test
    @DisplayName("비서를 기다리는 승인의 열린 멈춤 카드는 그 뒤 대화로 답했으면 닫고 주인 판정을 다시 읽게 하며, 답하지 않았으면 그대로 둔다")
    void closesOnlyAnsweredStuckCard() {
        ConnectorAction waiting = stuckWaiting();
        AgentExecution caller = caller();

        cards.close(caller);
        assertThat(waiting.handoff().closedAt()).as("대화로 답하지 않은 카드").isNull();
        verify(events, never()).publishEvent(any(Object.class));

        when(messages.countByConversationIdAndRoleAndSenderUserIdAndCreatedAtAfter(CONVERSATION, MessageRole.USER, OWNER, SHOWN)).thenReturn(1L);
        cards.close(caller);

        assertThat(waiting.handoff().closedAt()).isNotNull();
        verify(events).publishEvent(eq(new BrowserOwnerChanged(browser(OWNER))));
    }


    private ConnectorAction stuckWaiting() {
        UUID id = UUID.randomUUID();
        ConnectorAction action = ConnectorAction.decided(OWNER, ControlPlaneActions.CONNECTOR_ID, 1L, caller(),
            ControlPlaneActions.hermesTool(ControlPlaneActions.BROWSER_PAGE_ACT), ControlPlaneActions.BROWSER_PAGE_ACT,
            ControlPlaneActions.DECISION, false, "action", "args", SHOWN);
        ReflectionTestUtils.setField(action, "publicId", id);
        action.awaitApproval(SHOWN.plusSeconds(60));
        action.beginExecution(SHOWN);
        action.awaitHuman(ActionWaiting.AGENT, Duration.ofMinutes(5), SHOWN);
        action.handOff(ActionHandoff.open(HandoffNeed.UNEXPECTED_PAGE, "TAB1", SHOWN));
        when(actions.findLatestInScope(OWNER, CONVERSATION, ActionStatus.WAITING, null)).thenReturn(List.of(action));
        when(actions.findByPublicIdForUpdate(id)).thenReturn(Optional.of(action));
        return action;
    }


    private static AgentExecution caller() {
        AgentExecution caller = TestExecutions.execution();
        when(caller.userId()).thenReturn(OWNER);
        when(caller.conversationId()).thenReturn(CONVERSATION);
        when(caller.subtaskId()).thenReturn(null);
        return caller;
    }


    private static PlatformTransactionManager transactions() {
        PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        return manager;
    }
}
