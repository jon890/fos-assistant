package com.bifos.assistant.connector.browserlock.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.action.application.ConnectorActionSignals;
import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.HandoffOpenings;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Clock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

/** 가져간 일의 사람이 쓰는 중 카드를 적지 않는 때를 본다. 규칙은 {@code docs/features/browser/browser-lock/design.md} 의 「가져오기와 멈춤」 이다. */
class BrowserTakenNoticeWriterTest {

    private final ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
    private final ConnectorHandoffRepository handoffs = mock(ConnectorHandoffRepository.class);
    private final ProactiveCheckGuard checkGuard = mock(ProactiveCheckGuard.class);
    private final BrowserTakenNoticeWriter writer = new BrowserTakenNoticeWriter(handoffs, checkGuard,
        new HandoffOpenings(actions, mock(ConnectorActionSignals.class), mock(NotificationService.class), mock(ConversationNotices.class),
            mock(BrowserHumanHold.class)),
        mock(PlatformTransactionManager.class), Clock.systemUTC());


    @Test
    @DisplayName("먼저 살펴보기 트리는 사람 없는 읽기 실행이라 사람이 쓰는 중 카드를 적지 않는다")
    void skipsCheckTree() {
        AgentExecution caller = execution(null);
        when(checkGuard.isCheckTree(caller)).thenReturn(true);

        writer.record(caller);

        verify(actions, never()).saveAndFlush(any());
    }


    @Test
    @DisplayName("트리나 하위 작업에 열린 사람이 쓰는 중 카드가 있으면 하나 더 적지 않는다")
    void skipsWhenAlreadyOpen() {
        AgentExecution answer = execution(null);
        AgentExecution subtask = execution(9L);
        when(handoffs.existsOpenInTree(30L, HandoffNeed.HUMAN_BROWSER)).thenReturn(true);
        when(handoffs.existsOpenOfSubtask(9L, HandoffNeed.HUMAN_BROWSER)).thenReturn(true);

        writer.record(answer);
        writer.record(subtask);

        verify(actions, never()).saveAndFlush(any());
    }


    private static AgentExecution execution(Long subtaskId) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(31L);
        when(execution.userId()).thenReturn(7L);
        when(execution.conversationId()).thenReturn(3L);
        when(execution.treeRootId()).thenReturn(30L);
        when(execution.subtaskId()).thenReturn(subtaskId);
        return execution;
    }
}
