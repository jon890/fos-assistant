package com.bifos.assistant.connector.browserlock.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 브라우저를 쓴 일에서 그 일을 시킨 대화를 찾는지 본다. */
class ConnectorBrowserWorkConversationsTest {

    private static final Long OWNER = 1L;
    private static final Long OTHER = 2L;
    private static final Long CONVERSATION = 77L;
    private static final UUID CARD = UUID.fromString("0a1b2c3d-0000-4000-8000-000000000001");

    private final DelegatedSubtaskRepository subtasks = mock(DelegatedSubtaskRepository.class);
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
    private final ProductOfferRepository offers = mock(ProductOfferRepository.class);
    private final ConnectorBrowserWorkConversations conversations = new ConnectorBrowserWorkConversations(subtasks, executions, actions, offers);


    @Test
    @DisplayName("대화의 답, 하위 작업, 승인한 실행, 상품 카드의 결제는 저마다 그 일을 시킨 대화를 답하고 남의 열쇠면 답하지 않는다")
    void findsConversationOnlyForOwner() {
        AgentExecution run = mock(AgentExecution.class);
        when(run.userId()).thenReturn(OWNER);
        when(run.conversationId()).thenReturn(CONVERSATION);
        when(executions.findById(5L)).thenReturn(Optional.of(run));
        DelegatedSubtask subtask = mock(DelegatedSubtask.class);
        when(subtask.userId()).thenReturn(OWNER);
        when(subtask.conversationId()).thenReturn(CONVERSATION);
        when(subtasks.findById(6L)).thenReturn(Optional.of(subtask));
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.userId()).thenReturn(OWNER);
        when(action.conversationId()).thenReturn(CONVERSATION);
        when(actions.findByPublicId(CARD)).thenReturn(Optional.of(action));
        ProductOffer offer = mock(ProductOffer.class);
        when(offer.conversationId()).thenReturn(CONVERSATION);
        when(offers.findByPublicIdAndUserId(CARD, OWNER)).thenReturn(Optional.of(offer));

        for (String work : new String[] {BrowserTurnKeys.root(5L), BrowserTurnKeys.subtask(6L), BrowserTurnKeys.action(CARD), BrowserTurnKeys.offer(CARD)}) {
            assertThat(conversations.conversationOf(new BrowserKey(OWNER, work))).as(work).contains(CONVERSATION);
            assertThat(conversations.conversationOf(new BrowserKey(OTHER, work))).as("남의 " + work).isEmpty();
        }
    }


    @Test
    @DisplayName("대화 없이 도는 실행이거나 행이 없거나 모르는 열쇠면 대화를 답하지 않는다")
    void answersNothingWhenUnknown() {
        AgentExecution scheduled = mock(AgentExecution.class);
        when(scheduled.userId()).thenReturn(OWNER);
        when(scheduled.conversationId()).thenReturn(null);
        when(executions.findById(5L)).thenReturn(Optional.of(scheduled));

        for (String work : new String[] {BrowserTurnKeys.root(5L), BrowserTurnKeys.root(9L), BrowserTurnKeys.subtask(9L), "screen"}) {
            assertThat(conversations.conversationOf(new BrowserKey(OWNER, work))).as(work).isEmpty();
        }
    }
}
