package com.bifos.assistant.chat.turn.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryRecorder;
import com.bifos.assistant.chat.turn.application.dto.DelegationLine;
import com.bifos.assistant.chat.turn.application.dto.DelegationLineStatus;
import com.bifos.assistant.chat.turn.application.port.DelegationSubtaskStates;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DelegationLinesTest {
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final DelegationSubtaskStates states = mock(DelegationSubtaskStates.class);
    private final DelegationLines lines = new DelegationLines(executions, mock(ResultDeliveryRecorder.class), mock(AgentService.class),
        mock(ChatMessageRepository.class), states);


    @Test
    @DisplayName("실행이 성공해도 하위 작업이 사람 차례면 확인 필요이고, 이어서 끝나면 첫 실행 번호의 줄이 끝남으로 바뀐다")
    void showsCurrentSubtaskStateInSameLine() {
        ChatMessage answer = answer();
        AgentExecution first = child(20L, 5L);
        AgentExecution resumed = child(21L, 5L);
        when(executions.findByParentExecutionIdInAndDelegationKeyIsNotNullOrderByIdAsc(List.of(10L)))
            .thenReturn(List.of(first), List.of(first, resumed));
        when(states.read(1L, 2L, Set.of(5L)))
            .thenReturn(Map.of(5L, new DelegationSubtaskStates.State(DelegationLineStatus.WAITING, 20L)),
                Map.of(5L, new DelegationSubtaskStates.State(DelegationLineStatus.SUCCEEDED, 21L)));

        assertThat(lines.byAnswer(List.of(answer)).get(10L)).singleElement()
            .extracting(DelegationLine::executionId, DelegationLine::status, DelegationLine::statusExecutionId)
            .containsExactly(20L, DelegationLineStatus.WAITING, 20L);
        assertThat(lines.byAnswer(List.of(answer)).get(10L)).singleElement()
            .extracting(DelegationLine::executionId, DelegationLine::status, DelegationLine::statusExecutionId)
            .containsExactly(20L, DelegationLineStatus.SUCCEEDED, 21L);
    }


    @Test
    @DisplayName("하위 작업에 속하지 않은 위임은 지금처럼 실행 상태를 표시한다")
    void keepsExecutionStatusForStandaloneDelegation() {
        AgentExecution standalone = child(20L, null);
        when(executions.findByParentExecutionIdInAndDelegationKeyIsNotNullOrderByIdAsc(List.of(10L)))
            .thenReturn(List.of(standalone));

        assertThat(lines.byAnswer(List.of(answer())).get(10L)).singleElement()
            .extracting(DelegationLine::status, DelegationLine::statusExecutionId)
            .containsExactly(DelegationLineStatus.SUCCEEDED, null);
        verifyNoInteractions(states);
    }


    private static ChatMessage answer() {
        ChatMessage message = mock(ChatMessage.class);
        when(message.role()).thenReturn(MessageRole.ASSISTANT);
        when(message.executionId()).thenReturn(10L);
        return message;
    }


    private static AgentExecution child(Long id, Long subtaskId) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(id);
        when(execution.userId()).thenReturn(1L);
        when(execution.conversationId()).thenReturn(2L);
        when(execution.parentExecutionId()).thenReturn(10L);
        when(execution.subtaskId()).thenReturn(subtaskId);
        when(execution.agentId()).thenReturn(3L);
        when(execution.status()).thenReturn(ExecutionStatus.SUCCEEDED);
        return execution;
    }
}
