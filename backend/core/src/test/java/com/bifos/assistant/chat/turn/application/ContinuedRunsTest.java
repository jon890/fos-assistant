package com.bifos.assistant.chat.turn.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 카드를 띄운 실행에서 사용자의 처음 메시지를 찾는 길이다. */
class ContinuedRunsTest {

    private static final Long DAD = 7L;
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final ExecutionQuestions executionQuestions = mock(ExecutionQuestions.class);
    private final TurnQuestions questions = mock(TurnQuestions.class);
    private final ChatMessageRepository messages = mock(ChatMessageRepository.class);
    private final ContinuedRuns runs = new ContinuedRuns(executionQuestions, messages, executions, questions);


    private void run(Long id, Long root, Long userId, Long... before) {
        AgentExecution run = mock(AgentExecution.class);
        when(run.id()).thenReturn(id);
        when(run.treeRootId()).thenReturn(root);
        when(run.userId()).thenReturn(userId);
        when(executions.findById(id)).thenReturn(Optional.of(run));
        if (before.length == 1) {
            when(run.questionMessageId()).thenReturn(null);
            when(executionQuestions.continuedFrom(id)).thenReturn(Optional.of(before[0]));
            return;
        }
        // 사용자가 보낸 글이 연 실행이다. 카드 글이면 앞 실행들이 그 글에 적혀 있다
        ChatMessage message = mock(ChatMessage.class);
        when(message.continuedExecutionIds()).thenReturn(Set.of(before));
        when(run.questionMessageId()).thenReturn(id);
        when(messages.findById(id)).thenReturn(Optional.of(message));
    }


    @Test
    @DisplayName("맡긴 실행이 띄운 카드이고 앞서 다른 카드로 이어 간 답이어도, 거슬러 올라가 사용자가 처음 보낸 글을 찾는다")
    void followsDelegationAndContinuations() {
        run(1L, 1L, DAD);
        run(2L, 2L, DAD, 1L);
        run(3L, 2L, DAD);
        when(questions.saidByUser(1L, DAD)).thenReturn(Optional.of("메일 연결하고 정리해 줘"));

        assertThat(runs.firstRequest(3L, DAD)).contains("메일 연결하고 정리해 줘");
    }


    @Test
    @DisplayName("다른 사용자의 실행이거나 앞 실행이 여럿이거나 서로 맴돌면 처음 메시지를 정하지 않는다")
    void doesNotGuess() {
        run(1L, 1L, 8L);
        run(2L, 2L, DAD, 1L);
        run(3L, 3L, DAD, 1L, 2L);
        run(4L, 4L, DAD, 5L);
        run(5L, 5L, DAD, 4L);

        assertThat(runs.firstRequest(2L, DAD)).isEmpty();
        assertThat(runs.firstRequest(3L, DAD)).isEmpty();
        assertThat(runs.firstRequest(4L, DAD)).isEmpty();
        assertThat(runs.firstRequest(null, DAD)).isEmpty();
    }
}
