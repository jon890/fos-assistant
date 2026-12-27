package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.dto.ChatTurn;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunEvent;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.infra.client.HermesRunEventStream;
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
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 실행의 끝과 답이 함께 커밋되는지 본다. 따로 커밋하면 그 사이 프로세스가 죽을 때 답이 사라지고, 기동 정리는 {@code RUNNING} 줄만 보므로 찾지 못한다.
 */
@BackendIntegrationTest
class AnswerCommitTest {

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ChatService chat;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    HermesRunEventStream eventStream;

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
        AppUser saved = users.save(AppUser.of("answer-commit@example.com", "answer-commit", 1L, UserRole.MEMBER));
        primaries.make(saved, agents.save(Agent.of("answer-commit", "answer-commit", "answer-commit",
            "http://agent-runtime.test/p/answer-commit", CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE, saved.id())));
        user = new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
    }


    @Test
    @DisplayName("답을 저장하는 순간 밖에서 보는 실행은 아직 RUNNING 이고, 답과 완료가 함께 보인다")
    void completionIsInvisibleUntilAnswerIsSaved() {
        endsWith("completed");
        AtomicReference<ExecutionStatus> outside = observeStatusWhileSavingAnswer();

        ChatTurn turn = chat.send(user, null, "질문", "answer-commit");

        assertThat(outside.get()).isEqualTo(ExecutionStatus.RUNNING);
        assertThat(executions.findById(turn.executionId()).orElseThrow().status()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(messages.findById(turn.messageId()).orElseThrow().content()).isEqualTo("끝난 답");
    }


    @Test
    @DisplayName("중지한 답도 저장하는 순간 밖에서 보는 실행은 아직 RUNNING 이다")
    void cancellationIsInvisibleUntilPartialAnswerIsSaved() {
        endsWith("cancelled");
        streamPartialAnswer();
        AtomicReference<ExecutionStatus> outside = observeStatusWhileSavingAnswer();

        chat.stream(user, null, "질문", "answer-commit", event -> {
        });

        assertThat(outside.get()).isEqualTo(ExecutionStatus.RUNNING);
        assertThat(executions.findAll().getFirst().status()).isEqualTo(ExecutionStatus.CANCELLED);
        assertThat(messages.findAll()).extracting(ChatMessage::content).containsExactly("질문", "일부 답");
    }


    @Test
    @DisplayName("답을 저장하지 못하면 완료로 남기지 않고 사용량과 함께 실패로 적어 질문을 다시 시도할 수 있게 한다")
    void unsavedAnswerLeavesFailedExecution() {
        endsWith("completed");
        doThrow(new DataAccessResourceFailureException("답 메시지를 저장할 수 없다"))
            .when(messages).save(argThat((ChatMessage message) -> message != null && message.role() == MessageRole.ASSISTANT));

        assertThatThrownBy(() -> chat.send(user, null, "질문", "answer-commit")).isInstanceOf(DataAccessResourceFailureException.class);

        AgentExecution row = executions.findAll().getFirst();
        assertThat(row.status()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(row.errorCode()).isEqualTo("INTERNAL_ERROR");
        assertThat(row.totalTokens()).isEqualTo(15L);
        assertThat(executionEvents.findAll()).extracting(ExecutionEvent::eventType)
            .contains(ExecutionEventType.RUN_FAILED).doesNotContain(ExecutionEventType.RUN_COMPLETED);
        assertThat(messages.findAll()).extracting(ChatMessage::role).containsExactly(MessageRole.USER);
    }


    @ParameterizedTest
    @ValueSource(strings = {"completed", "cancelled"})
    @DisplayName("실제로 돈 모델을 Hermes 에 묻는 조회는 DB 트랜잭션을 열기 전에 한다")
    void sessionLookupRunsOutsideTransaction(String status) {
        stub().willAnswer(command -> new HermesRunResult(
            "run-0", command.sessionId(), status, "끝난 답", null, null, null, new TokenUsage(10L, null, 5L, 15L), null));
        List<Boolean> inTransaction = new CopyOnWriteArrayList<>();
        stub().onSessionRuntime(() -> inTransaction.add(TransactionSynchronizationManager.isActualTransactionActive()));

        chat.stream(user, null, "질문", "answer-commit", event -> {
        });

        assertThat(inTransaction).isNotEmpty().containsOnly(false);
    }


    /** 답 메시지를 저장하는 순간, 다른 스레드의 새 트랜잭션이 읽은 실행 상태다. 프로세스가 그때 죽으면 남을 상태다. */
    private AtomicReference<ExecutionStatus> observeStatusWhileSavingAnswer() {
        AtomicReference<ExecutionStatus> outside = new AtomicReference<>();
        doAnswer(invocation -> {
            outside.set(CompletableFuture.supplyAsync(() -> executions.findAll().getFirst().status()).get(10, TimeUnit.SECONDS));
            // 저장소는 인터페이스라 spy 의 원래 메서드를 부를 수 없다. 바꾸지 않은 저장 메서드로 같은 트랜잭션에서 저장한다
            return messages.saveAndFlush(invocation.<ChatMessage>getArgument(0));
        }).when(messages).save(argThat((ChatMessage message) -> message != null && message.role() == MessageRole.ASSISTANT));
        return outside;
    }


    private void endsWith(String status) {
        stub().willAnswer(command -> HermesRunResult.of(
            "run-0", command.sessionId(), status, "끝난 답", "model", "provider", new TokenUsage(10L, null, 5L, 15L)));
    }


    private void streamPartialAnswer() {
        doAnswer(invocation -> {
            Consumer<HermesRunEvent> onEvent = invocation.getArgument(3);
            onEvent.accept(new HermesRunEvent("message.delta", "일부 답", null, null, null, null));
            return null;
        }).when(eventStream).open(any(), any(), any(), any(), any(), any());
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }
}
