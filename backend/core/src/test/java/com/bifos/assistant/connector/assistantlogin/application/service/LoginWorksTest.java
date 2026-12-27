package com.bifos.assistant.connector.assistantlogin.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 저장한 비밀번호를 넣은 횟수를 세는 일의 번호다. */
@DisplayName("로그인 횟수를 세는 일의 번호")
class LoginWorksTest {

    private final ExecutionQuestions questions = mock(ExecutionQuestions.class);
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final LoginWorks works = new LoginWorks(questions, executions);


    private AgentExecution execution(Long id, Long root, Long subtask) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(id);
        when(execution.userId()).thenReturn(7L);
        when(execution.treeRootId()).thenReturn(root);
        when(execution.subtaskId()).thenReturn(subtask);
        when(executions.findById(id)).thenReturn(Optional.of(execution));
        return execution;
    }


    @Test
    @DisplayName("카드를 두 번 거쳐 이어 가도 처음 실행의 번호이고, 새 부탁은 새 번호다")
    void followsContinuations() {
        execution(10L, 10L, null);
        execution(21L, 20L, null);
        AgentExecution last = execution(30L, 30L, null);
        when(questions.continuedFrom(20L)).thenReturn(Optional.of(10L));
        when(questions.continuedFrom(30L)).thenReturn(Optional.of(21L));

        assertThat(works.of(last)).contains("turn:10");
        assertThat(works.of(execution(40L, 40L, null))).contains("turn:40");
    }


    @Test
    @DisplayName("하위 작업은 다시 실행해도 하위 작업의 번호다")
    void usesSubtask() {
        assertThat(works.of(execution(50L, 10L, 3L))).contains("subtask:3");
    }


    @Test
    @DisplayName("앞 실행을 적지 못한 이어 가기는 번호가 없어 저장한 비밀번호를 넣지 못한다")
    void unknownWhenLinkMissing() {
        AgentExecution next = execution(30L, 30L, null);
        works.continued(30L, 10L);

        assertThat(works.of(next)).isEmpty();
    }


    @Test
    @DisplayName("앞 실행이 적혀 있지 않으면 한 번 더 적어, 서버가 다시 떠도 처음 실행의 번호로 센다")
    void writesMissingLink() {
        execution(10L, 10L, null);
        AgentExecution next = execution(30L, 30L, null);
        when(questions.continuedFrom(30L)).thenReturn(Optional.empty(), Optional.of(10L));

        works.continued(30L, 10L);

        verify(questions).continueFrom(30L, 10L);
        assertThat(new LoginWorks(questions, executions).of(next)).contains("turn:10");
    }


    @Test
    @DisplayName("앞 실행이 적힌 이어 가기는 처음 실행의 번호를 그대로 쓴다")
    void knownWhenLinked() {
        execution(10L, 10L, null);
        AgentExecution next = execution(30L, 30L, null);
        when(questions.continuedFrom(30L)).thenReturn(Optional.of(10L));
        works.continued(30L, 10L);

        assertThat(works.of(next)).contains("turn:10");
    }
}
