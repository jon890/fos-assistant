package com.bifos.assistant.chat;

import com.bifos.assistant.testsupport.TestPrimaryAgents;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.dto.ChatTurn;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.dto.TurnClosed;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.hermes.infra.client.HermesRunEventStream;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.runtime.domain.ToolDetailScope;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.dto.HermesRunEvent;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

@BackendIntegrationTest
class ChatStopTest {

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ChatService chat;

    @Autowired
    ConversationAccess access;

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

    @Autowired
    MemoryRepository memories;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    TurnCancellation turns;

    @Autowired
    HermesRunEventStream eventStream;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    private CurrentUser member(String email, String profileName) {
        AppUser user = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        primaries.make(user, agents.save(Agent.of(
            profileName,
            profileName,
            profileName,
            "http://agent-runtime.test/p/" + profileName,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            user.id())));
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private void hermesStreams(HermesRunEvent... events) {
        doAnswer(invocation -> {
            Consumer<HermesRunEvent> onEvent = invocation.getArgument(3);
            for (HermesRunEvent event : events) {
                onEvent.accept(event);
            }
            return null;
        })
            .when(eventStream)
            .open(any(), any(), any(), any(), any(), any(ToolDetailScope.class));
    }


    private AgentExecution latestExecution(CurrentUser user) {
        return executions
            .findByUserIdOrderByIdDesc(user.id(), PageRequest.of(0, 1))
            .getFirst();
    }


    private List<ExecutionEventType> eventTypes(Long executionId) {
        return executionEvents.findByExecutionIdInOrderByExecutionIdAscSequenceAsc(List.of(executionId)).stream()
            .map(ExecutionEvent::eventType)
            .toList();
    }


    @BeforeEach
    void reset() {
        stub().reset();
        executionEvents.deleteAll();
        executions.deleteAll();
        messages.deleteAll();
        agents.deleteAll();
        memories.deleteAll();
        users.deleteAll();
    }


    @Test
    @DisplayName("도는 turn을 멈추면 취소 상태와 멈춘 자리까지의 스트림 답을 남긴다")
    void stoppingRunningTurnLeavesCancelledStateAndHermesResult() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of(
            "run-stop", "session", "cancelled", "", "model", "provider", TokenUsage.empty()));
        hermesStreams(new HermesRunEvent("message.delta", "절반", null, null, null, null));
        stub().beforeAwait(() -> chat.stop(dad, latestExecution(dad).id()));

        List<ChatEvent> relayed = new ArrayList<>();
        chat.stream(dad, null, "멈춰 줘", "dad", relayed::add);

        ChatEvent stopped = relayed.getLast();
        assertThat(stopped.type()).isEqualTo("stopped");
        assertThat(stub().stopped()).containsExactly("run-stop");
        assertThat(executions.findById(stopped.executionId()).orElseThrow().status())
            .isEqualTo(ExecutionStatus.CANCELLED);
        assertThat(messages.findByConversationIdOrderByIdAsc(access.requireOwnId(dad, stopped.conversationId())))
            .last()
            .satisfies(message -> {
                assertThat(message.role()).isEqualTo(MessageRole.ASSISTANT);
                assertThat(message.content()).isEqualTo("절반");
            });
        assertThat(eventTypes(stopped.executionId())).contains(ExecutionEventType.RUN_CANCELLED);
    }


    @Test
    @DisplayName("중지로 끝난 turn 은 닫힐 때 stopped 가 참이다")
    void stoppedTurnClosesWithStoppedTrue() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of(
            "run-stop", "session", "cancelled", "절반", "model", "provider", TokenUsage.empty()));
        stub().beforeAwait(() -> chat.stop(dad, latestExecution(dad).id()));
        List<TurnClosed> closed = new CopyOnWriteArrayList<>();
        turns.addCloseListener(closed::add);

        ChatTurn turn = chat.send(dad, null, "멈춰 줘", "dad");

        Long conversationId = executions.findById(turn.executionId()).orElseThrow().conversationId();
        assertThat(closed)
            .filteredOn(it -> it.conversationId().equals(conversationId))
            .singleElement()
            .satisfies(it -> assertThat(it.stopped()).isTrue());
    }


    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("완료와 중지 사건은 저장한 답과 실행을 가리키고 잠금 닫기보다 먼저 전달된다")
    void emitsPersistedTerminalEventBeforeClosingTurn(boolean cancelled) {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of(
            "run-terminal", "session", cancelled ? "cancelled" : "completed",
            cancelled ? "" : "남긴 답", "model", "provider", TokenUsage.empty()));
        if (cancelled) {
            hermesStreams(new HermesRunEvent("message.delta", "남긴 답", null, null, null, null));
            stub().beforeAwait(() -> chat.stop(dad, latestExecution(dad).id()));
        }
        List<String> order = new CopyOnWriteArrayList<>();
        List<ChatEvent> relayed = new ArrayList<>();
        turns.addCloseListener(closed -> order.add("closed"));

        chat.stream(dad, null, "질문", "dad", event -> {
            relayed.add(event);
            order.add(event.type());
        });

        String terminalType = cancelled ? "stopped" : "done";
        assertThat(order).endsWith(terminalType, "closed");
        assertThat(relayed).filteredOn(event -> List.of("done", "stopped").contains(event.type()))
            .singleElement().isEqualTo(relayed.getLast());
        ChatEvent terminal = relayed.getLast();
        Long conversationId = access.requireOwnId(dad, terminal.conversationId());
        assertThat(messages.findByConversationIdOrderByIdAsc(conversationId))
            .extracting(message -> message.role()).containsExactly(MessageRole.USER, MessageRole.ASSISTANT);
        assertThat(messages.findById(terminal.messageId()).orElseThrow())
            .satisfies(answer -> {
                assertThat(answer.conversationId()).isEqualTo(conversationId);
                assertThat(answer.executionId()).isEqualTo(terminal.executionId());
                assertThat(answer.content()).isEqualTo("남긴 답");
            });
        assertThat(executions.findById(terminal.executionId()).orElseThrow())
            .satisfies(execution -> {
                assertThat(execution.conversationId()).isEqualTo(conversationId);
                assertThat(execution.status())
                    .isEqualTo(cancelled ? ExecutionStatus.CANCELLED : ExecutionStatus.SUCCEEDED);
            });
    }


    @Test
    @DisplayName("중지하지 않고 끝난 turn 은 닫힐 때 stopped 가 거짓이다")
    void finishedTurnClosesWithStoppedFalse() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of(
            "run-done", "session", "completed", "완료", "model", "provider", TokenUsage.empty()));
        List<TurnClosed> closed = new CopyOnWriteArrayList<>();
        turns.addCloseListener(closed::add);

        ChatTurn turn = chat.send(dad, null, "완료해 줘", "dad");

        Long conversationId = executions.findById(turn.executionId()).orElseThrow().conversationId();
        assertThat(closed)
            .filteredOn(it -> it.conversationId().equals(conversationId))
            .singleElement()
            .satisfies(it -> assertThat(it.stopped()).isFalse());
    }


    @Test
    @DisplayName("중지한 답은 스트림 조각으로 남고 후속 질문은 같은 session으로 보낸다")
    void keepsStreamChunksAndReusesSessionAfterStop() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willAnswer(command -> HermesRunResult.of(
            "run-stop", command.sessionId(), "cancelled", "", "model", "provider", TokenUsage.empty()));
        hermesStreams(new HermesRunEvent("message.delta", "앞부분", null, null, null, null));
        stub().beforeAwait(() -> chat.stop(dad, latestExecution(dad).id()));

        List<ChatEvent> relayed = new ArrayList<>();
        chat.stream(dad, null, "멈춰 줘", "dad", relayed::add);

        Long conversationId = access.requireOwnId(dad, relayed.getLast().conversationId());
        assertThat(messages.findByConversationIdOrderByIdAsc(conversationId))
            .last()
            .satisfies(message -> assertThat(message.content()).isEqualTo("앞부분"));

        stub().beforeAwait(() -> {
        });
        stub().willAnswer(command -> HermesRunResult.of(
            "run-next", command.sessionId(), "completed", "이어서 답함", "model", "provider", TokenUsage.empty()));
        chat.send(dad, conversationId, "앞부분에 이어서 답해 줘", "dad");

        assertThat(stub().received()).hasSize(2);
        String firstSession = stub().received().getFirst().sessionId();
        assertThat(firstSession).startsWith("fos-");
        assertThat(stub().received().getLast().sessionId()).isEqualTo(firstSession);
    }


    @Test
    @DisplayName("중지한 결과와 스트림 조각이 모두 비면 답 메시지를 만들지 않는다")
    void createsNoReplyMessageWhenStoppedOutputAndChunksAreBothEmpty() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of(
            "run-stop", "session", "cancelled", "", "model", "provider", TokenUsage.empty()));
        stub().beforeAwait(() -> chat.stop(dad, latestExecution(dad).id()));

        List<ChatEvent> relayed = new ArrayList<>();
        chat.stream(dad, null, "멈춰 줘", "dad", relayed::add);

        ChatEvent stopped = relayed.getLast();
        assertThat(stopped.type()).isEqualTo("stopped");
        assertThat(stopped.messageId()).isNull();
        assertThat(messages.findByConversationIdOrderByIdAsc(access.requireOwnId(dad, stopped.conversationId())))
            .singleElement()
            .satisfies(message -> assertThat(message.role()).isEqualTo(MessageRole.USER));
    }


    @Test
    @DisplayName("중지한 run 의 output 에 Hermes 안내 글이 와도 답으로 저장하지 않아 [다시 시도] 할 수 있다")
    void doesNotStoreCancelledRunOutputSoQuestionCanBeRetried() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of(
            "run-stop", "session", "cancelled",
            "Stopped before this turn started. Your message was not processed.",
            "model", "provider", TokenUsage.empty()));
        stub().beforeAwait(() -> chat.stop(dad, latestExecution(dad).id()));

        List<ChatEvent> relayed = new ArrayList<>();
        chat.stream(dad, null, "멈춰 줘", "dad", relayed::add);

        ChatEvent stopped = relayed.getLast();
        assertThat(stopped.type()).isEqualTo("stopped");
        Long conversationId = access.requireOwnId(dad, stopped.conversationId());
        assertThat(messages.findByConversationIdOrderByIdAsc(conversationId))
            .singleElement()
            .satisfies(message -> assertThat(message.role()).isEqualTo(MessageRole.USER));

        stub().beforeAwait(() -> {
        });
        stub().willAnswer(command -> HermesRunResult.of(
            "run-retry", command.sessionId(), "completed", "다시 답함", "model", "provider", TokenUsage.empty()));
        List<ChatEvent> retried = new ArrayList<>();
        chat.retryQuestion(dad, conversationId, retried::add);

        assertThat(retried.getLast().type()).isEqualTo("done");
        assertThat(messages.findByConversationIdOrderByIdAsc(conversationId))
            .last()
            .satisfies(message -> assertThat(message.content()).isEqualTo("다시 답함"));
    }


    @Test
    @DisplayName("정상 답이 있는 질문은 다시 시도를 거절한다")
    void rejectsRetryWhenQuestionHasAnswer() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of(
            "run-ok", "session", "completed", "답", "model", "provider", TokenUsage.empty()));
        List<ChatEvent> relayed = new ArrayList<>();
        chat.stream(dad, null, "질문", "dad", relayed::add);
        Long conversationId = access.requireOwnId(dad, relayed.getLast().conversationId());

        assertThatThrownBy(() -> chat.retryQuestion(dad, conversationId, event -> {
        }))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.MESSAGE_NOT_LATEST);
    }


    @Test
    @DisplayName("다른 사용자의 도는 실행은 찾을 수 없다고 응답한다")
    void respondsNotFoundForOtherUsersRunningExecution() {
        CurrentUser dad = member("dad@example.com", "dad");
        CurrentUser mom = member("mom@example.com", "mom");
        stub().willReturn(HermesRunResult.of(
            "run-stop", "session", "cancelled", "", "model", "provider", TokenUsage.empty()));
        stub().beforeAwait(() -> {
            assertThatThrownBy(() -> chat.stop(mom, latestExecution(dad).id()))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException)ex).code())
                .isEqualTo(ErrorCode.EXECUTION_NOT_FOUND);
            chat.stop(dad, latestExecution(dad).id());
        });

        ChatTurn turn = chat.send(dad, null, "멈춰 줘", "dad");

        assertThat(executions.findById(turn.executionId()).orElseThrow().status())
            .isEqualTo(ExecutionStatus.CANCELLED);
    }


    @Test
    @DisplayName("끝난 실행을 멈추면 실행이 끝났다고 응답한다")
    void stoppingFinishedRunRespondsThatItEnded() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of(
            "run-done", "session", "completed", "완료", "model", "provider", TokenUsage.empty()));
        ChatTurn turn = chat.send(dad, null, "완료해 줘", "dad");

        assertThatThrownBy(() -> chat.stop(dad, turn.executionId()))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.EXECUTION_NOT_RUNNING);
    }


    @Test
    @DisplayName("중지 전송이 실패하면 다음 요청이 같은 run에 다시 보낸다")
    void nextRequestResendsToSameRunWhenStopSendFails() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of(
            "run-retry", "session", "cancelled", "", "model", "provider", TokenUsage.empty()));
        AtomicInteger attempts = new AtomicInteger();
        stub().onStop(runId -> {
            if (attempts.getAndIncrement() == 0) {
                throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "temporary failure");
            }
        });
        stub().beforeAwait(() -> {
            Long executionId = latestExecution(dad).id();
            assertThatThrownBy(() -> chat.stop(dad, executionId))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException)ex).code())
                .isEqualTo(ErrorCode.HERMES_UNAVAILABLE);
            chat.stop(dad, executionId);
        });

        chat.send(dad, null, "멈춰 줘", "dad");

        assertThat(stub().stopped()).containsExactly("run-retry", "run-retry");
    }


    @Test
    @DisplayName("Hermes 중지 전송이 실패하면 실행과 스트림을 계속 받는다")
    void keepsReceivingRunAndStreamWhenHermesStopSendFails() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of(
            "run-continue", "session", "completed", "계속한 답", "model", "provider", TokenUsage.empty()));
        stub().onStop(runId -> {
            throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "stop failed");
        });
        doAnswer(invocation -> {
            Consumer<HermesRunEvent> onEvent = invocation.getArgument(3);
            assertThatThrownBy(() -> chat.stop(dad, latestExecution(dad).id()))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException)ex).code())
                .isEqualTo(ErrorCode.HERMES_UNAVAILABLE);
            onEvent.accept(new HermesRunEvent("message.delta", "조각", null, null, null, null));
            return null;
        })
            .when(eventStream)
            .open(any(), any(), any(), any(), any(), any(ToolDetailScope.class));

        List<ChatEvent> relayed = new ArrayList<>();
        chat.stream(dad, null, "계속해 줘", "dad", relayed::add);

        assertThat(relayed)
            .extracting(ChatEvent::type)
            .contains("delta", "done")
            .doesNotContain("stopped");
        assertThat(executions
            .findById(relayed.getLast().executionId())
            .orElseThrow()
            .status())
                .isEqualTo(ExecutionStatus.SUCCEEDED);
    }


    @Test
    @DisplayName("에이전트 행이 없는 자식 실행은 건너뛰고 루트 실행을 취소로 끝낸다")
    void skipsChildRunWithoutAgentRowAndEndsRootRunAsCancelled() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of(
            "run-root", "session", "cancelled", "", "model", "provider", TokenUsage.empty()));
        stub().beforeAwait(() -> {
            AgentExecution root = latestExecution(dad);
            // 에이전트 번호가 가리키는 행이 없는 자식이다. 같은 루트를 가리키며 아직 돈다.
            executions.save(AgentExecution.builder()
                .userId(dad.id())
                .agentId(-1L)
                .parentExecutionId(root.id())
                .rootExecutionId(root.id())
                .profileName("gone")
                .hermesRunId("run-child")
                .costMode(CostMode.SUBSCRIPTION)
                .status(ExecutionStatus.RUNNING)
                .startedAt(Instant.now())
                .build());
            chat.stop(dad, root.id());
        });

        ChatTurn turn = chat.send(dad, null, "자식이 있는 채로 멈춰 줘", "dad");

        assertThat(executions.findById(turn.executionId()).orElseThrow().status())
            .isEqualTo(ExecutionStatus.CANCELLED);
        assertThat(stub().stopped()).containsExactly("run-root");
    }


    @Test
    @DisplayName("중지 요청을 두 번 받아도 성공한 run에는 한 번만 보낸다")
    void sendsToSucceededRunOnlyOnceEvenIfStopRequestedTwice() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of(
            "run-once", "session", "cancelled", "", "model", "provider", TokenUsage.empty()));
        stub().beforeAwait(() -> {
            Long executionId = latestExecution(dad).id();
            chat.stop(dad, executionId);
            chat.stop(dad, executionId);
        });

        chat.send(dad, null, "한 번만 멈춰 줘", "dad");

        assertThat(stub().stopped()).containsExactly("run-once");
    }


    @Test
    @DisplayName("겹친 중지 두 개 가운데 먼저 온 것이 실패로 끝난 뒤 나중 것이 성공하면 실행을 취소로 끝내고 더 돌리지 않는다")
    void keepsRunStoppedWhenOverlappingStopSucceedsAfterEarlierStopFailed() throws Exception {
        CurrentUser dad = member("dad@example.com", "dad");
        // 취소 표시가 풀리면 빈 답으로 끝난 실행을 다시 제출한다.
        stub().willReturn(HermesRunResult.of(
            "run-overlap", "session", "completed", "", "model", "provider", TokenUsage.empty()));
        ExecutorService executor = Executors.newFixedThreadPool(2);
        AtomicReference<Future<?>> failing = new AtomicReference<>();
        AtomicReference<Future<?>> succeeding = new AtomicReference<>();
        CountDownLatch bothRequested = new CountDownLatch(2);
        AtomicInteger attempts = new AtomicInteger();
        // 두 요청 모두 취소 표시를 세운 뒤 run 이 있는지 본다.
        doAnswer(invocation -> {
            bothRequested.countDown();
            return invocation.callRealMethod();
        })
            .when(turns)
            .hasRuns(any());
        stub().onStop(runId -> {
            try {
                if (attempts.getAndIncrement() == 0) {
                    Long executionId = latestExecution(dad).id();
                    succeeding.set(executor.submit(() -> chat.stop(dad, executionId)));
                    assertThat(bothRequested.await(5, TimeUnit.SECONDS)).isTrue();
                    throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "temporary failure");
                }
                // 나중 중지는 먼저 온 중지가 실패로 답하고 난 뒤에 Hermes 가 받아들인다.
                assertThatThrownBy(() -> failing.get().get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(ApiException.class);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new AssertionError(ex);
            }
        });
        stub().beforeAwait(() -> {
            if (failing.get() != null) {
                return;
            }
            Long executionId = latestExecution(dad).id();
            failing.set(executor.submit(() -> chat.stop(dad, executionId)));
            assertThatThrownBy(() -> failing.get().get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(ApiException.class);
            try {
                succeeding.get().get(5, TimeUnit.SECONDS);
            } catch (Exception ex) {
                throw new AssertionError(ex);
            }
        });
        ChatTurn turn;
        try {
            turn = chat.send(dad, null, "두 번 눌러도 멈춰 줘", "dad");
        } finally {
            executor.shutdownNow();
        }

        assertThat(stub().received()).as("Hermes 에 제출한 실행").hasSize(1);
        assertThat(turn.cancelled()).isTrue();
        assertThat(executions.findById(turn.executionId()).orElseThrow().status())
            .isEqualTo(ExecutionStatus.CANCELLED);
    }


    @Test
    @DisplayName("겹친 중지 두 개 가운데 앞 요청은 실패하고 마지막 요청은 예외로 끝나면 취소 표시를 되돌려 답을 끝까지 받는다")
    void restoresRunningStateWhenEarlierStopFailsAndLastStopThrows() throws Exception {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of(
            "run-both-failed", "session", "completed", "끝까지 받은 답", "model", "provider", TokenUsage.empty()));
        ExecutorService executor = Executors.newFixedThreadPool(2);
        AtomicReference<Future<?>> throwing = new AtomicReference<>();
        CountDownLatch bothRequested = new CountDownLatch(2);
        CountDownLatch firstEnded = new CountDownLatch(1);
        AtomicInteger requests = new AtomicInteger();
        // 두 요청 모두 취소 표시를 세운 뒤 run 이 있는지 본다. 나중 요청은 앞 요청이 실패로 끝난 다음 예외로 끝난다.
        doAnswer(invocation -> {
            bothRequested.countDown();
            if (requests.getAndIncrement() == 0) {
                return invocation.callRealMethod();
            }
            assertThat(firstEnded.await(5, TimeUnit.SECONDS)).isTrue();
            throw new IllegalStateException("temporary database failure");
        })
            .when(turns)
            .hasRuns(any());
        stub().onStop(runId -> {
            Long executionId = latestExecution(dad).id();
            throwing.set(executor.submit(() -> chat.stop(dad, executionId)));
            try {
                assertThat(bothRequested.await(5, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new AssertionError(ex);
            }
            throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "stop failed");
        });
        AtomicBoolean cancelledAfterBothEnded = new AtomicBoolean(true);
        stub().beforeAwait(() -> {
            Long executionId = latestExecution(dad).id();
            assertThatThrownBy(() -> chat.stop(dad, executionId))
                .isInstanceOfSatisfying(
                    ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.HERMES_UNAVAILABLE));
            firstEnded.countDown();
            assertThatThrownBy(() -> throwing.get().get(5, TimeUnit.SECONDS))
                .hasCauseInstanceOf(IllegalStateException.class);
            cancelledAfterBothEnded.set(turns.isCancelled(executionId));
        });
        ChatTurn turn;
        try {
            turn = chat.send(dad, null, "둘 다 실패하면 계속해 줘", "dad");
        } finally {
            executor.shutdownNow();
        }

        assertThat(cancelledAfterBothEnded).as("두 중지가 모두 오류로 끝난 뒤의 취소 표시").isFalse();
        assertThat(turn.cancelled()).isFalse();
        assertThat(turn.assistantText()).isEqualTo("끝까지 받은 답");
    }


    @Test
    @DisplayName("중지 요청 하나가 예외로 끝나고 멈춘 run 이 없으면 취소 표시를 되돌려 답을 끝까지 받는다")
    void restoresRunningStateWhenSingleStopThrows() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of(
            "run-single-failed", "session", "completed", "끝까지 받은 답", "model", "provider", TokenUsage.empty()));
        doThrow(new IllegalStateException("temporary database failure")).when(turns).hasRuns(any());
        AtomicBoolean cancelledAfterStop = new AtomicBoolean(true);
        stub().beforeAwait(() -> {
            Long executionId = latestExecution(dad).id();
            assertThatThrownBy(() -> chat.stop(dad, executionId)).isInstanceOf(IllegalStateException.class);
            cancelledAfterStop.set(turns.isCancelled(executionId));
        });

        ChatTurn turn = chat.send(dad, null, "중지가 오류로 끝나면 계속해 줘", "dad");

        assertThat(cancelledAfterStop).as("중지가 오류로 끝난 뒤의 취소 표시").isFalse();
        assertThat(turn.cancelled()).isFalse();
        assertThat(turn.assistantText()).isEqualTo("끝까지 받은 답");
    }


    @Test
    @DisplayName("제출 전에 중지 전송이 실패해도 다음 중지 요청이 같은 run에 다시 보낸다")
    void nextStopResendsToSameRunEvenIfStopSendBeforeSubmitFails() throws Exception {
        CurrentUser dad = member("dad@example.com", "dad");
        ExecutorService executor = Executors.newSingleThreadExecutor();
        AtomicReference<Future<?>> firstStop = new AtomicReference<>();
        CountDownLatch awaitingFirstStop = new CountDownLatch(1);
        AtomicInteger attempts = new AtomicInteger();
        stub().onStop(runId -> {
            if (attempts.getAndIncrement() == 0) {
                throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "temporary failure");
            }
        });
        doAnswer(invocation -> {
            awaitingFirstStop.countDown();
            return invocation.callRealMethod();
        })
            .when(turns)
            .awaitFirstStop(any());
        // 첫 중지 요청이 run 없이 첫 중지 결과를 기다리기 시작한 뒤에 제출을 끝낸다.
        // 제출이 먼저 run 을 등록하면 그 요청이 run 을 직접 다시 멈춰 성공할 수 있다.
        stub().willAnswer(command -> {
            Long executionId = latestExecution(dad).id();
            firstStop.set(executor.submit(() -> chat.stop(dad, executionId)));
            try {
                assertThat(awaitingFirstStop.await(1, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new AssertionError(ex);
            }
            return HermesRunResult.of(
                "run-before-submit-retry", "session", "cancelled", "", "model", "provider", TokenUsage.empty());
        });
        stub().beforeAwait(() -> {
            assertThatThrownBy(() -> firstStop.get().get(1, TimeUnit.SECONDS))
                .hasCauseInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException)ex.getCause()).code()).isEqualTo(ErrorCode.HERMES_UNAVAILABLE));
            chat.stop(dad, latestExecution(dad).id());
        });
        try {
            chat.send(dad, null, "제출 전에 실패해도 멈춰 줘", "dad");
        } finally {
            executor.shutdownNow();
        }

        assertThat(stub().stopped()).containsExactly("run-before-submit-retry", "run-before-submit-retry");
    }


    @Test
    @DisplayName("제출이 보낸 중지가 실패해도 같은 중지 요청이 다시 보내 성공하면 성공으로 답한다")
    void answersSuccessWhenSameStopRequestResendsAfterSubmitSentStopFailed() throws Exception {
        CurrentUser dad = member("dad@example.com", "dad");
        ExecutorService executor = Executors.newSingleThreadExecutor();
        AtomicReference<Future<?>> firstStop = new AtomicReference<>();
        AtomicInteger attempts = new AtomicInteger();
        stub().onStop(runId -> {
            if (attempts.getAndIncrement() == 0) {
                throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "temporary failure");
            }
        });
        // 중지 요청이 취소 표시를 남긴 뒤 run 이 있는지 보는 것을, 제출이 run 을 등록하며 보낸 중지가 실패할 때까지 미룬다.
        // 그 요청이 같은 run 에 다시 보내 Hermes 가 받아들였으므로 중지는 성공이다.
        doAnswer(invocation -> {
            long deadline = System.nanoTime() + Duration.ofSeconds(1).toNanos();
            while (attempts.get() == 0 && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            return invocation.callRealMethod();
        })
            .when(turns)
            .hasRuns(any());
        stub().willAnswer(command -> {
            Long executionId = latestExecution(dad).id();
            firstStop.set(executor.submit(() -> chat.stop(dad, executionId)));
            assertThat(awaitCancelled(executionId)).isTrue();
            return HermesRunResult.of(
                "run-retried-by-stop", "session", "completed", "", "model", "provider", TokenUsage.empty());
        });
        stub().beforeAwait(() -> {
            try {
                firstStop.get().get(1, TimeUnit.SECONDS);
            } catch (Exception ex) {
                throw new AssertionError(ex);
            }
        });
        ChatTurn turn;
        try {
            turn = chat.send(dad, null, "제출과 중지가 겹쳐도 멈춰 줘", "dad");
        } finally {
            executor.shutdownNow();
        }

        assertThat(stub().stopped()).containsExactly("run-retried-by-stop", "run-retried-by-stop");
        assertThat(turn.cancelled()).isTrue();
        assertThat(executions.findById(turn.executionId()).orElseThrow().status())
            .isEqualTo(ExecutionStatus.CANCELLED);
    }


    @Test
    @DisplayName("제출 전에 run 없음을 본 중지 요청이 같은 run을 다시 멈추면 첫 중지가 실패했어도 성공으로 답한다")
    void answersSuccessWhenStopThatSawNoRunBeforeSubmitStopsSameRunAgain() throws Exception {
        CurrentUser dad = member("dad@example.com", "dad");
        ExecutorService executor = Executors.newSingleThreadExecutor();
        AtomicReference<Future<?>> firstStop = new AtomicReference<>();
        CountDownLatch sawNoRuns = new CountDownLatch(1);
        AtomicInteger attempts = new AtomicInteger();
        stub().onStop(runId -> {
            if (attempts.getAndIncrement() == 0) {
                throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "temporary failure");
            }
        });
        // 중지 요청이 run 이 없다고 본 뒤, 제출이 run 을 등록하며 보낸 첫 중지가 실패할 때까지 다시 보내기를 미룬다.
        // 그 뒤 요청이 같은 run 에 다시 보내 Hermes 가 받아들였으므로 중지는 성공이다.
        doAnswer(invocation -> {
            Object result = invocation.callRealMethod();
            sawNoRuns.countDown();
            return result;
        })
            .when(turns)
            .hasRuns(any());
        doAnswer(invocation -> {
            long deadline = System.nanoTime() + Duration.ofSeconds(1).toNanos();
            while (attempts.get() == 0 && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            return invocation.callRealMethod();
        })
            .when(turns)
            .pendingStops(any());
        stub().willAnswer(command -> {
            Long executionId = latestExecution(dad).id();
            firstStop.set(executor.submit(() -> chat.stop(dad, executionId)));
            try {
                assertThat(sawNoRuns.await(1, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new AssertionError(ex);
            }
            return HermesRunResult.of(
                "run-raced-before-submit", "session", "cancelled", "", "model", "provider", TokenUsage.empty());
        });
        stub().beforeAwait(() -> {
            try {
                firstStop.get().get(1, TimeUnit.SECONDS);
            } catch (Exception ex) {
                throw new AssertionError("멈춘 run 을 두고 중지 요청이 실패로 답했다", ex);
            }
        });
        ChatTurn turn;
        try {
            turn = chat.send(dad, null, "run 을 보기 전에 멈춰 줘", "dad");
        } finally {
            executor.shutdownNow();
        }

        assertThat(stub().stopped()).containsExactly("run-raced-before-submit", "run-raced-before-submit");
        assertThat(turn.cancelled()).isTrue();
    }


    @Test
    @DisplayName("제출 전에 중지를 요청해도 등록된 run을 곧바로 멈춘다")
    void stoppingBeforeSubmitStopsRegisteredRunImmediately() throws Exception {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of(
            "run-race", "session", "cancelled", "", "model", "provider", TokenUsage.empty()));
        ExecutorService executor = Executors.newSingleThreadExecutor();
        AtomicReference<Future<?>> stopRequest = new AtomicReference<>();
        CountDownLatch requested = new CountDownLatch(1);
        try {
            stub().willAnswer(command -> {
                Long executionId = latestExecution(dad).id();
                stopRequest.set(executor.submit(() -> {
                    requested.countDown();
                    chat.stop(dad, executionId);
                }));
                try {
                    assertThat(requested.await(1, TimeUnit.SECONDS)).isTrue();
                    assertThat(awaitCancelled(executionId)).isTrue();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(ex);
                }
                return HermesRunResult.of(
                    "run-race", "session", "cancelled", "", "model", "provider", TokenUsage.empty());
            });

            ChatTurn turn = chat.send(dad, null, "제출 전에 멈춰 줘", "dad");

            stopRequest.get().get(1, TimeUnit.SECONDS);
            assertThat(stub().stopped()).containsExactly("run-race");
            assertThat(executions.findById(turn.executionId()).orElseThrow().status())
                .isEqualTo(ExecutionStatus.CANCELLED);
        } finally {
            executor.shutdownNow();
        }
    }


    @Test
    @DisplayName("Hermes 제출 전 중지는 run 없이 성공하고 취소로 끝난다")
    void stopBeforeHermesSubmitSucceedsWithoutRunAndEndsCancelled() throws Exception {
        CurrentUser dad = member("dad@example.com", "dad");
        ExecutorService executor = Executors.newSingleThreadExecutor();
        AtomicReference<Future<?>> stop = new AtomicReference<>();
        try {
            doAnswer(invocation -> {
                invocation.callRealMethod();
                Long executionId = invocation.getArgument(1);
                stop.set(executor.submit(() -> chat.stop(dad, executionId)));
                assertThat(awaitCancelled(executionId)).isTrue();
                return null;
            })
                .when(turns)
                .rekey(any(), any());

            ChatTurn turn = chat.send(dad, null, "제출 전 중지", "dad");

            stop.get().get(1, TimeUnit.SECONDS);
            assertThat(stub().received()).isEmpty();
            assertThat(turn.cancelled()).isTrue();
        } finally {
            executor.shutdownNow();
        }
    }


    @Test
    @DisplayName("완료를 저장한 뒤 닫기 전 중지는 실행이 끝났다고 응답한다")
    void stopAfterSavingCompletionBeforeCloseRespondsThatRunEnded() throws Exception {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of(
            "run-completed", "session", "completed", "완료", "model", "provider", TokenUsage.empty()));
        ExecutorService executor = Executors.newSingleThreadExecutor();
        AtomicReference<Future<?>> stop = new AtomicReference<>();
        try {
            doAnswer(invocation -> {
                invocation.callRealMethod();
                stop.set(executor.submit(
                    () -> chat.stop(dad, latestExecution(dad).id())));
                return null;
            })
                .when(turns)
                .markFinished(any());

            chat.send(dad, null, "완료 경합", "dad");

            assertThatThrownBy(() -> stop.get().get(1, TimeUnit.SECONDS))
                .hasCauseInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException)ex.getCause()).code())
                    .isEqualTo(ErrorCode.EXECUTION_NOT_RUNNING));
        } finally {
            executor.shutdownNow();
        }
    }


    @Test
    @DisplayName("한 번에 받는 turn도 도는 동안 멈출 수 있다")
    void nonStreamTurnCanAlsoBeStoppedWhileRunning() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of(
            "run-sync", "session", "cancelled", "중단", "model", "provider", TokenUsage.empty()));
        stub().beforeAwait(() -> chat.stop(dad, latestExecution(dad).id()));

        ChatTurn turn = chat.send(dad, null, "멈춰 줘", "dad");

        assertThat(turn.cancelled()).isTrue();
        assertThat(stub().stopped()).containsExactly("run-sync");
    }


    @Test
    @DisplayName("같은 대화에서 도는 turn이 있으면 다음 turn을 거절한다")
    void rejectsNextTurnWhileTurnRunsInSameConversation() throws Exception {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(HermesRunResult.of(
            "run-busy", "session", "completed", "완료", "model", "provider", TokenUsage.empty()));
        CountDownLatch awaiting = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        stub().beforeAwait(() -> {
            awaiting.countDown();
            try {
                assertThat(release.await(1, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new AssertionError(ex);
            }
        });
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<ChatTurn> first = executor.submit(() -> chat.send(dad, null, "첫 질문", "dad"));
            assertThat(awaiting.await(1, TimeUnit.SECONDS)).isTrue();
            Long conversationId = latestExecution(dad).conversationId();

            assertThatThrownBy(() -> chat.send(dad, conversationId, "두 번째 질문", "dad"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException)ex).code())
                .isEqualTo(ErrorCode.CONVERSATION_BUSY);

            release.countDown();
            first.get(1, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }


    private boolean awaitCancelled(Long executionId) {
        long deadline = System.nanoTime() + Duration.ofSeconds(1).toNanos();
        while (System.nanoTime() < deadline) {
            if (turns.isCancelled(executionId)) {
                return true;
            }
            Thread.onSpinWait();
        }
        return false;
    }
}
