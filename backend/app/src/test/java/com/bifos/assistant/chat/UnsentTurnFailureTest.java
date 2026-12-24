package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.attachment.application.AttachmentService;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;

/** 실행 줄을 만든 뒤 Hermes 에 보내기 전에 DB 오류가 나면 그 실행이 {@code RUNNING} 으로 남지 않는지 본다. */
@BackendIntegrationTest
class UnsentTurnFailureTest {

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ChatService chat;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    AttachmentService attachments;

    @Autowired
    TurnCancellation turns;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository executionEvents;

    private CurrentUser user;


    @BeforeEach
    void setUp() {
        stub().reset();
        executionEvents.deleteAll();
        executions.deleteAll();
        messages.deleteAll();
        agents.deleteAll();
        users.deleteAll();
        AppUser saved = users.save(AppUser.of("unsent-turn@example.com", "unsent-turn", 1L, UserRole.MEMBER));
        primaries.make(saved, agents.save(Agent.of("unsent-turn", "unsent-turn", "unsent-turn",
            "http://agent-runtime.test/p/unsent-turn", CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE, saved.id())));
        user = new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
    }


    @Test
    @DisplayName("보내기 직전 첨부를 읽지 못하면 실행을 실패로 닫고 원래 오류를 올리며, 다음 질문은 답을 받는다")
    void attachmentReadFailureClosesExecution() {
        // 첫 읽기는 실행 줄을 만들기 전의 입력 조립이고, 둘째 읽기가 실행 줄을 만든 뒤다
        doCallRealMethod().doThrow(new DataAccessResourceFailureException("첨부를 읽을 수 없다")).doCallRealMethod().when(attachments).allOf(any());

        assertThatThrownBy(() -> chat.send(user, null, "질문", "unsent-turn")).isInstanceOf(DataAccessResourceFailureException.class)
            .hasMessageContaining("첨부를 읽을 수 없다");

        assertClosedAsFailed();
        assertNextQuestionIsAnswered();
    }


    @Test
    @DisplayName("실행 줄을 만든 바로 뒤에 실패해도 실행을 실패로 닫고 원래 오류를 올리며, 다음 질문은 답을 받는다")
    void failureRightAfterStartClosesExecution() {
        doThrow(new DataAccessResourceFailureException("실행을 이을 수 없다")).doCallRealMethod().when(turns).rekey(any(), any());

        assertThatThrownBy(() -> chat.stream(user, null, "질문", "unsent-turn", event -> {
        })).isInstanceOf(DataAccessResourceFailureException.class).hasMessageContaining("실행을 이을 수 없다");

        assertClosedAsFailed();
        assertNextQuestionIsAnswered();
    }


    private void assertClosedAsFailed() {
        assertThat(executions.findAll()).singleElement().satisfies(row -> {
            assertThat(row.status()).isEqualTo(ExecutionStatus.FAILED);
            assertThat(row.errorCode()).isEqualTo("INTERNAL_ERROR");
            assertThat(row.submittedAt()).as("Hermes 에 보내지 않았다").isNull();
        });
        assertThat(executionEvents.findAll()).extracting(ExecutionEvent::eventType).contains(ExecutionEventType.RUN_FAILED);
    }


    private void assertNextQuestionIsAnswered() {
        stub().willAnswer(command -> HermesRunResult.of(
            "run-0", command.sessionId(), "completed", "끝난 답", "model", "provider", new TokenUsage(10L, null, 5L, 15L)));

        chat.send(user, null, "다시 질문", "unsent-turn");

        assertThat(executions.findAll()).extracting(AgentExecution::status).contains(ExecutionStatus.SUCCEEDED).doesNotContain(ExecutionStatus.RUNNING);
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }
}
