package com.bifos.assistant.chat.turn.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.application.ConversationSessions;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.chat.turn.application.dto.Routed;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.context.application.TurnDate;
import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.usage.execution.application.ExecutionDeliveryWriter;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;

/** 실행 줄을 만든 뒤 표시를 저장하지 못했을 때 그 줄을 닫는지 본다. */
@ExtendWith(MockitoExtension.class)
class ChatTurnLifecycleBeginTest {

    @Mock
    private ConversationSessions sessions;
    @Mock
    private AgentRuntimes runtimes;
    @Mock
    private OpenWorkInstructions openWork;
    @Mock
    private TurnDate turnDate;
    @Mock
    private ExecutionRecorder executions;
    @Mock
    private ExecutionDeliveryWriter executionMarks;
    @Mock
    private ChatRunEvents chatRunEvents;
    @InjectMocks
    private ChatTurnLifecycle lifecycle;


    @Test
    @DisplayName("사람이 없는 실행이라는 표시를 저장하지 못하면 실행 줄을 실패로 닫고 원래 오류를 올린다")
    void closesExecutionWhenUnattendedMarkFails() {
        Routed routed = new Routed(mock(Conversation.class), mock(Agent.class), List.of(), null, null, false, null);
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(17L);
        when(sessions.ensure(any())).thenReturn(new RunSession("session", "session"));
        when(runtimes.continuesSession(any(), any())).thenReturn(true);
        when(executions.start(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(execution);
        RuntimeException lost = new DataAccessResourceFailureException("표시를 저장할 수 없다");
        doThrow(lost).when(executionMarks).markUnattended(17L);

        assertThatThrownBy(() -> lifecycle.begin(null, routed, "지시", List.of(), new AssembledContext("지침", 2).withInstructionSet(InstructionTestSupport.sets().current()), null, ModelChoice.defaults(), null,
            new TurnIntent.Scheduled("예약 작업"), null, event -> {
            })).isSameAs(lost);

        verify(chatRunEvents).failBeforeRun(any(), eq(lost));
    }
}
