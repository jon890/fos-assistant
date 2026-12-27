package com.bifos.assistant.orchestration.subtask.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.dto.AgentLabel;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.nextturn.application.DelegationLineNotifier;
import com.bifos.assistant.chat.nextturn.application.dto.DelegationFinished;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.DelegationLines;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnResponseTimes;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.dto.DelegationLine;
import com.bifos.assistant.chat.turn.application.dto.DelegationLineStatus;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

class DelegationLineFinishOrderTest {

    @Test
    @DisplayName("실행 종료 사건이 오면 하위 작업의 멈춤을 저장한 뒤 확인 필요인 맡긴 줄을 보낸다")
    void publishesAfterSettlingSubtask() {
        AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
        AgentExecution execution = mock(AgentExecution.class);
        when(executions.findById(20L)).thenReturn(Optional.of(execution));
        when(execution.id()).thenReturn(20L);
        when(execution.subtaskId()).thenReturn(5L);
        when(execution.userId()).thenReturn(1L);
        SubtaskAttempts attempts = mock(SubtaskAttempts.class);
        DelegationLines lines = mock(DelegationLines.class);
        when(lines.settledSubtaskDelegation(20L)).thenAnswer(invocation -> {
            verify(attempts).settleRunning(1L, 5L, null);
            return Optional.of(new DelegationLine(20L, 10L, DelegationLineStatus.WAITING, AgentLabel.of(null), 20L));
        });
        Conversation conversation = mock(Conversation.class);
        when(conversation.publicId()).thenReturn(UUID.randomUUID());
        ConversationRepository conversations = mock(ConversationRepository.class);
        when(conversations.findById(2L)).thenReturn(Optional.of(conversation));
        ConversationEventHub hub = mock(ConversationEventHub.class);
        DelegationLineNotifier notifier = new DelegationLineNotifier(lines, conversations, hub, mock(TurnResponseTimes.class));

        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(DelegationLineNotifier.class, () -> notifier);
            context.registerBean(SubtaskScheduler.class, () -> new SubtaskScheduler(mock(DelegatedSubtaskRepository.class), null, null, attempts,
                null, null, null, null, null, null, null, executions, null, mock(TurnCancellation.class), null, null, mock(BrowserTurns.class),
                null, null, context));
            context.refresh();
            context.publishEvent(new DelegationFinished(2L, 20L));
        }

        var sent = ArgumentCaptor.forClass(ChatEvent.class);
        verify(hub).publish(eq(2L), sent.capture());
        assertThat(sent.getValue().delegation().status()).isEqualTo(DelegationLineStatus.WAITING);
    }
}
