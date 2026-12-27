package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

import com.bifos.assistant.chat.conversation.domain.Followed;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.nextturn.application.NextTurnDispatcher;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.turn.application.dto.PendingQueue;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.PlanEdit;
import com.bifos.assistant.testsupport.PendingQueueFixtures;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.attachment.infra.repository.ChatAttachmentRepository;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.hermes.infra.client.HermesRunEventStream;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.nextturn.application.dto.PendingResumeCancelled;
import org.springframework.data.domain.PageRequest;

/**
 * turn 이 도는 동안 보낸 글이 대기 줄에 쌓였다가 다음 turn 으로 합쳐 가는지 본다(ADR-048).
 *
 * <p>대기 메시지로 연 turn 은 테스트 스레드 밖의 가상 스레드에서 돈다. 검사마다 그 turn 이 끝날 때까지 기다린 뒤
 * 단언한다. 남은 대기 행은 다른 검사 문맥의 기동 확인이 turn 으로 보내므로 앞뒤에서 비운다.
 */
@BackendIntegrationTest
@RecordApplicationEvents
class PendingMessageServiceTest {

    private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);
    private static final Instant QUEUED_AT = Instant.parse("2026-09-30T00:00:00Z");

    /** 답 조각은 이 검사가 보지 않는다. 실제 스트림 주소로 연결하지 않게 대역으로 둔다. */
    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    HermesRunEventStream eventStream;

    @Autowired
    PendingMessageService pending;

    @Autowired
    ChatService chat;

    @Autowired
    NextTurnDispatcher dispatcher;

    @Autowired
    ConversationEventHub hub;

    @Autowired
    TurnCancellation turns;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    PendingMessageStore pendingRows;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ChatAttachmentRepository attachmentRows;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository executionEvents;

    @Autowired
    MemoryRepository memories;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    ApplicationEvents applicationEvents;

    private CurrentUser dad;
    private Agent chief;
    private Conversation conversation;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
        // 이 문맥이 뜰 때 기동 확인이 앞 검사들이 남긴 대기 행으로 연 turn 이 있을 수 있다. 지우기 전에 끝나기를 기다린다.
        awaitAllIdle();
        stub().reset();
        PendingQueueFixtures.clearAll(jdbc);
        executionEvents.deleteAll();
        executions.deleteAll();
        attachmentRows.deleteAll();
        messages.deleteAll();
        agents.deleteAll();
        memories.deleteAll();
        users.deleteAll();

        dad = signedUp("dad@example.com", "dad");
        chief = primaries.make(dad, agents.save(agent("dad", "비서", dad.id())));
        conversation = conversations.save(Conversation.startedForRoom(dad.id(), "대화", chief.id(), Instant.now()));
        stub().willReturn(result("run", "답"));
    }


    @AfterEach
    void tearDown() {
        stub().releaseSubmits();
        awaitAllIdle();
        PendingQueueFixtures.clearAll(jdbc);
    }


    @Test
    @DisplayName("대기 줄이 깨진 대화도 다음 turn 을 정하는 자리가 예외 없이 지나 위임 결과로 넘어간다")
    void skipsUnreadableQueueWithoutThrowing() {
        jdbc.update("UPDATE conversation SET pending_messages = ? WHERE id = ?", "{\"version\":2}", conversation.id());

        // 예외가 나면 이 검사가 실패한다.
        dispatcher.tryNext(conversation.id());
        assertThat(stub().received()).as("깨진 줄로 연 turn").isEmpty();
    }


    @Test
    @DisplayName("turn 이 도는 동안 더한 두 글은 그 turn 이 끝난 뒤 합쳐져 사용자 메시지 하나로 간다")
    void sendsTwoQueuedMessagesMergedAfterRunningTurnEnds() throws InterruptedException {
        List<ChatEvent> received = new CopyOnWriteArrayList<>();
        Runnable unsubscribe = hub.subscribe(conversation.id(), received::add);
        PendingQueue queued;
        try {
            Thread running = startHeldTurn("질문");
            pending.enqueue(dad, conversation.id(), "첫째 글");
            queued = pending.enqueue(dad, conversation.id(), "둘째 글");
            assertThat(queued.held()).isFalse();
            assertThat(queued.items()).extracting(PendingMessage::content).containsExactly("첫째 글", "둘째 글");
            assertThat(stub().received()).as("앞 turn 이 도는 동안 Hermes 에 보낸 것").hasSize(1);

            stub().releaseSubmits();
            running.join(WAIT_LIMIT.toMillis());
            awaitIdle(conversation.id());
        } finally {
            unsubscribe.run();
        }

        String merged = "첫째 글\n\n둘째 글";
        assertThat(stub().received()).hasSize(2);
        assertThat(stub().received().get(1).input()).endsWith(merged);
        List<ChatMessage> history = messages.findByConversationIdOrderByIdAsc(conversation.id());
        assertThat(history)
            .extracting(ChatMessage::role)
            .containsExactly(MessageRole.USER, MessageRole.ASSISTANT, MessageRole.USER, MessageRole.ASSISTANT);
        assertThat(history.get(2).content()).isEqualTo(merged);
        List<SentParts.Part> expectedParts = queued.items().stream()
            .map(item -> new SentParts.Part(item.id(), item.content().length(), item.createdAt()))
            .toList();
        assertThat(history.get(2).sentParts().parts()).as("글마다의 경계").isEqualTo(expectedParts);
        assertThat(rowsOf(conversation)).as("보낸 뒤 남은 대기 행").isEmpty();
        assertThat(conversations.findById(conversation.id()).orElseThrow().autoTurnCount())
            .isZero();

        assertThat(received)
            .extracting(ChatEvent::type)
            .as("대화 단위로 받은 사건")
            .containsSubsequence("pending", "user", "started", "done");
        ChatEvent user = received.stream()
            .filter(event -> "user".equals(event.type()))
            .findFirst()
            .orElseThrow();
        assertThat(user.text()).isEqualTo(merged);
        assertThat(user.messageId()).isEqualTo(history.get(2).id());
        assertThat(user.conversationId()).isEqualTo(conversation.publicId());
        assertThat(user.parts()).as("user 사건의 경계").isEqualTo(expectedParts);
    }


    @Test
    @DisplayName("대기 줄에 둔 카드 글의 표시는 저장한 JSON 을 다시 읽어도 남고, 함께 보내는 조각에도 그 글에만 붙는다")
    void keepsCardMarkThroughStoredQueue() {
        PendingMessages queue = PendingMessages.EMPTY
            .append("사람이 쓴 글", Instant.parse("2026-12-03T01:00:00Z"))
            .append("카드가 만든 글", Instant.parse("2026-12-03T01:00:01Z"), null, null, PlanEdit.NONE, TextSource.CARD, 7L, false);

        PendingMessages read = PendingMessageStore.decode(PendingMessageStore.encode(queue));

        assertThat(read.questionParts().parts()).extracting(SentParts.Part::card).containsExactly(null, true);
        assertThat(read.questionParts().continuedExecutionIds()).as("사람이 쓴 글이 함께 있으면 새 부탁이다").isEmpty();
        PendingMessages cards = PendingMessageStore.decode(PendingMessageStore.encode(read.without(List.of(read.items().getFirst().id()))));
        assertThat(cards.questionParts().continuedExecutionIds()).as("카드 글만 남으면 그 카드의 실행을 잇는다").containsExactly(7L);
        assertThat(cards.prependCarried(List.of(new PendingMessages.Carried(31L, "답 중에 쓴 글", false)), Instant.parse("2026-12-03T01:00:02Z"))
            .questionParts().continuedExecutionIds()).as("이미 보인 사람의 말풍선과 함께 가도 새 부탁이다").isEmpty();
    }


    @Test
    @DisplayName("도는 turn 이 없을 때 더하면 곧바로 turn 이 열려 그 글이 간다")
    void sendsImmediatelyWhenNoTurnIsRunning() {
        pending.enqueue(dad, conversation.id(), "바로 갈 글");
        awaitIdle(conversation.id());

        assertThat(stub().received()).hasSize(1);
        assertThat(stub().received().getFirst().input()).endsWith("바로 갈 글");
        List<ChatMessage> history = messages.findByConversationIdOrderByIdAsc(conversation.id());
        assertThat(history).extracting(ChatMessage::role).containsExactly(MessageRole.USER, MessageRole.ASSISTANT);
        assertThat(history.getFirst().sentParts().parts())
            .as("글이 하나여도 보낸 시각을 남긴다")
            .extracting(SentParts.Part::length)
            .containsExactly("바로 갈 글".length());
        assertThat(rowsOf(conversation)).isEmpty();
    }


    @Test
    @DisplayName("취소한 대기 메시지는 가지 않고 같은 번호를 다시 취소하면 없는 것으로 답한다")
    void sendsOnlyRemainingMessageAfterCancelAndRejectsSecondCancel() {
        TurnHandle running = turns.open(dad.id(), conversation.id());
        Long cancelledId;
        try {
            PendingQueue queued = pending.enqueue(dad, conversation.id(), "취소할 글");
            pending.enqueue(dad, conversation.id(), "남길 글");
            cancelledId = queued.items().getFirst().id();

            pending.cancel(dad, conversation.id(), cancelledId);
        } finally {
            turns.close(running);
        }
        awaitIdle(conversation.id());

        assertThat(stub().received()).hasSize(1);
        assertThat(stub().received().getFirst().input()).endsWith("남길 글").doesNotContain("취소할 글");
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id())
            .getFirst()
            .content())
                .isEqualTo("남길 글");
        assertThatCode(() -> pending.cancel(dad, conversation.id(), cancelledId), ErrorCode.PENDING_MESSAGE_NOT_FOUND);
    }


    @Test
    @DisplayName("이어 하기 글은 끼우지 않고 대기 줄에 들어가며, 취소하면 그 브리핑 답과 항목을 담은 사건이 한 번 나온다")
    void cancellingResumeTextPublishesEvent() {
        ResumeRef resume = new ResumeRef(88L, "r1");
        TurnHandle running = turns.open(dad.id(), conversation.id());
        try {
            PendingQueue queued = pending.enqueueResume(dad, conversation.id(), "어제 멈춘 일 이어서 해 줘", resume);
            PendingQueue plain = pending.enqueue(dad, conversation.id(), "보통 글");
            PendingMessage added = queued.items().getFirst();
            assertThat(added.resume()).isEqualTo(resume);
            assertThat(added.steering()).isFalse();

            pending.cancel(dad, conversation.id(), plain.items().getLast().id());
            assertThat(applicationEvents.stream(PendingResumeCancelled.class)).isEmpty();
            pending.cancel(dad, conversation.id(), added.id());
        } finally {
            turns.close(running);
        }
        awaitIdle(conversation.id());

        assertThat(applicationEvents.stream(PendingResumeCancelled.class))
            .containsExactly(new PendingResumeCancelled(conversation.id(), dad.id(), resume));
        assertThat(stub().received()).isEmpty();
    }


    @Test
    @DisplayName("대기 메시지가 다섯이면 여섯째를 받지 않는다")
    void rejectsSixthMessage() {
        TurnHandle running = turns.open(dad.id(), conversation.id());
        try {
            for (int index = 1; index <= 5; index++) {
                pending.enqueue(dad, conversation.id(), "글 " + index);
            }

            assertThatCode(() -> pending.enqueue(dad, conversation.id(), "글 6"), ErrorCode.PENDING_QUEUE_FULL);

            assertThat(rowsOf(conversation)).hasSize(5);
        } finally {
            PendingQueueFixtures.clearAll(jdbc);
            turns.close(running);
        }
    }


    @Test
    @DisplayName("합친 길이가 8000자를 넘으면 받지 않고 꼭 8000자면 받는다")
    void rejectsWhenMergedLengthExceedsLimitAndAcceptsAtLimit() {
        TurnHandle running = turns.open(dad.id(), conversation.id());
        try {
            pending.enqueue(dad, conversation.id(), "가".repeat(4000));

            // 사이에 넣는 빈 줄이 두 글자라 4000 + 2 + 3999 = 8001 이다.
            assertThatCode(
                () -> pending.enqueue(dad, conversation.id(), "나".repeat(3999)), ErrorCode.PENDING_QUEUE_FULL);
            assertThat(rowsOf(conversation)).hasSize(1);

            PendingQueue atLimit = pending.enqueue(dad, conversation.id(), "다".repeat(3998));
            assertThat(atLimit.items()).hasSize(2);
        } finally {
            PendingQueueFixtures.clearAll(jdbc);
            turns.close(running);
        }
    }


    @Test
    @DisplayName("도는 turn 을 중지하면 멈춘 뒤 대기하던 글을 합쳐 한 번만 보낸다")
    void sendsQueuedMessagesOnceAfterStop() {
        stub().willReturnInOrder(cancelled("run-stop"), result("run-next", "다음 답"));
        onceBeforeTurnCompletes(() -> {
            pending.enqueue(dad, conversation.id(), "첫 글");
            pending.enqueue(dad, conversation.id(), "둘째 글");
            chat.stop(dad, latestExecutionId());
        });
        AtomicReference<Long> stoppedExecutionId = new AtomicReference<>();

        chat.stream(dad, conversation.id(), "질문", null, event -> {
            if ("stopped".equals(event.type())) {
                stoppedExecutionId.set(event.executionId());
            }
        });
        awaitIdle(conversation.id());

        assertThat(executions.findById(stoppedExecutionId.get()).orElseThrow().status())
            .as("중지한 turn 의 실행 줄")
            .isEqualTo(ExecutionStatus.CANCELLED);
        assertSentOnceAfterStop("첫 글\n\n둘째 글");
    }


    @Test
    @DisplayName("중지 요청이 겹쳐도 대기하던 글은 한 번만 보낸다")
    void sendsQueuedMessageOnceWhenStopsOverlap() {
        stub().willReturnInOrder(cancelled("run-stop"), result("run-next", "다음 답"));
        onceBeforeTurnCompletes(() -> {
            pending.enqueue(dad, conversation.id(), "기다린 글");
            Long executionId = latestExecutionId();
            CompletableFuture<Void> first = CompletableFuture.runAsync(() -> chat.stop(dad, executionId), Thread::startVirtualThread);
            CompletableFuture<Void> second = CompletableFuture.runAsync(() -> chat.stop(dad, executionId), Thread::startVirtualThread);
            CompletableFuture.allOf(first, second).join();
        });

        chat.stream(dad, conversation.id(), "질문", null, event -> {
        });
        awaitIdle(conversation.id());

        assertSentOnceAfterStop("기다린 글");
    }


    @Test
    @DisplayName("이미 멈춘 답에 중지를 다시 보내면 거절하고 이어서 보낸 글의 답은 멈추지 않는다")
    void lateStopDoesNotTouchTheNextTurn() {
        stub().willReturnInOrder(cancelled("run-stop"), result("run-next", "다음 답"));
        AtomicReference<Long> stopped = new AtomicReference<>();
        onceBeforeTurnCompletes(() -> {
            pending.enqueue(dad, conversation.id(), "기다린 글");
            stopped.set(latestExecutionId());
            chat.stop(dad, stopped.get());
        });
        chat.stream(dad, conversation.id(), "질문", null, event -> {
        });

        assertThatCode(() -> chat.stop(dad, stopped.get()), ErrorCode.EXECUTION_NOT_RUNNING);
        awaitIdle(conversation.id());

        assertSentOnceAfterStop("기다린 글");
        assertThat(executions.findById(latestExecutionId()).orElseThrow().status()).isEqualTo(ExecutionStatus.SUCCEEDED);
    }


    @Test
    @DisplayName("중지에 실패하면 도는 답을 끝까지 받고 대기하던 글은 그 뒤에 한 번만 보낸다")
    void sendsQueuedMessageOnceAfterAnswerWhenStopFails() {
        stub().willReturnInOrder(result("run-first", "첫 답"), result("run-next", "다음 답"));
        AtomicReference<Integer> submittedAtFailure = new AtomicReference<>();
        stub().onStop(runId -> {
            throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "stop refused");
        });
        onceBeforeTurnCompletes(() -> {
            pending.enqueue(dad, conversation.id(), "기다린 글");
            assertThatCode(() -> chat.stop(dad, latestExecutionId()), ErrorCode.HERMES_UNAVAILABLE);
            submittedAtFailure.set(stub().received().size());
        });

        chat.stream(dad, conversation.id(), "질문", null, event -> {
        });
        awaitIdle(conversation.id());

        assertThat(submittedAtFailure.get()).as("중지에 실패한 때 Hermes 에 보낸 것").isEqualTo(1);
        assertSentOnceAfterStop("기다린 글");
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id()))
            .extracting(ChatMessage::content)
            .containsExactly("질문", "첫 답", "기다린 글", "다음 답");
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("겹친 중지 두 개 가운데 앞의 것이 실패하고 나중 것이 성공하든 둘 다 실패하든 대기하던 글은 빠지지 않고 한 번만 간다")
    void sendsQueuedMessageOnceWhenOverlappingStopFails(boolean laterSucceeds) {
        stub().willReturnInOrder(laterSucceeds ? cancelled("run-first") : result("run-first", "첫 답"), result("run-next", "다음 답"));
        CountDownLatch bothRequested = new CountDownLatch(2);
        // 두 요청 모두 취소 표시를 세운 뒤 run 이 있는지 본다
        doAnswer(invocation -> {
            bothRequested.countDown();
            return invocation.callRealMethod();
        }).when(turns).hasRuns(any());
        AtomicReference<CompletableFuture<Void>> later = new AtomicReference<>();
        AtomicInteger attempts = new AtomicInteger();
        stub().onStop(runId -> {
            if (attempts.getAndIncrement() == 0) {
                Long executionId = latestExecutionId();
                later.set(CompletableFuture.runAsync(() -> chat.stop(dad, executionId), Thread::startVirtualThread));
                awaitUntil("나중 중지의 취소 표시", () -> bothRequested.getCount() == 0);
                throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "stop refused");
            }
            if (!laterSucceeds) {
                throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "stop refused");
            }
        });
        AtomicReference<Integer> submittedAfterStops = new AtomicReference<>();
        onceBeforeTurnCompletes(() -> {
            pending.enqueue(dad, conversation.id(), "기다린 글");
            try {
                chat.stop(dad, latestExecutionId());
            } catch (ApiException ex) {
                assertThat(ex.code()).isEqualTo(ErrorCode.HERMES_UNAVAILABLE);
            }
            later.get().handle((done, ex) -> null).join();
            assertThat(later.get().isCompletedExceptionally()).as("나중 중지의 실패").isEqualTo(!laterSucceeds);
            submittedAfterStops.set(stub().received().size());
        });

        chat.stream(dad, conversation.id(), "질문", null, event -> {
        });
        awaitIdle(conversation.id());

        assertThat(submittedAfterStops.get()).as("답이 닫히기 전에 Hermes 에 보낸 것").isEqualTo(1);
        assertSentOnceAfterStop("기다린 글");
    }


    @Test
    @DisplayName("중지가 Hermes 연결 실패가 아닌 예외로 끝나도 답을 끝까지 받고 대기하던 글은 그 뒤에 한 번만 보낸다")
    void sendsQueuedMessageOnceAfterAnswerWhenStopThrows() {
        stub().willReturnInOrder(result("run-first", "첫 답"), result("run-next", "다음 답"));
        doThrow(new IllegalStateException("temporary database failure")).when(turns).hasRuns(any());
        onceBeforeTurnCompletes(() -> {
            pending.enqueue(dad, conversation.id(), "기다린 글");
            assertThatThrownBy(() -> chat.stop(dad, latestExecutionId())).isInstanceOf(IllegalStateException.class);
        });

        chat.stream(dad, conversation.id(), "질문", null, event -> {
        });
        awaitIdle(conversation.id());

        assertSentOnceAfterStop("기다린 글");
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id()))
            .extracting(ChatMessage::content)
            .containsExactly("질문", "첫 답", "기다린 글", "다음 답");
    }


    @Test
    @DisplayName("대기하던 글이 없으면 중지한 뒤 새 turn 을 열지 않는다")
    void opensNothingAfterStopWithoutQueuedMessage() {
        stub().willReturnInOrder(cancelled("run-stop"), result("run-next", "다음 답"));
        onceBeforeTurnCompletes(() -> chat.stop(dad, latestExecutionId()));
        List<ChatEvent> received = new CopyOnWriteArrayList<>();
        Runnable unsubscribe = hub.subscribe(conversation.id(), received::add);

        try {
            chat.stream(dad, conversation.id(), "질문", null, event -> {
            });
            awaitIdle(conversation.id());
        } finally {
            unsubscribe.run();
        }

        assertThat(stub().received()).hasSize(1);
        assertThat(rowsOf(conversation)).isEmpty();
        assertThat(pendingEventsIn(received)).as("대기 줄이 바뀌었다는 사건").isZero();
    }


    @Test
    @DisplayName("중지한 turn 의 잠금이 풀리기 전에 다음 turn 을 정해도 대기하던 글은 잠금이 풀린 뒤 한 번만 간다")
    void sendsQueuedMessageOnceEvenWhenDispatchedBeforeLockReleased() {
        stub().willReturnInOrder(cancelled("run-stop"), result("run-next", "다음 답"));
        onceBeforeTurnCompletes(() -> {
            pending.enqueue(dad, conversation.id(), "기다린 글");
            chat.stop(dad, latestExecutionId());
        });
        AtomicReference<Integer> submittedBeforeRelease = new AtomicReference<>();

        chat.stream(dad, conversation.id(), "질문", null, event -> {
            if ("stopped".equals(event.type())) {
                // stopped 는 잠금을 풀기 전에 온다
                dispatcher.tryNext(conversation.id());
                submittedBeforeRelease.set(stub().received().size());
            }
        });
        awaitIdle(conversation.id());

        assertThat(submittedBeforeRelease.get()).as("잠금이 풀리기 전에 Hermes 에 보낸 것").isEqualTo(1);
        assertSentOnceAfterStop("기다린 글");
    }


    @Test
    @DisplayName("보내기 실패로 이미 멈춰 있던 대기 줄은 도는 답을 중지해도 멈춘 채로 남는다")
    void keepsAlreadyHeldQueueAfterStop() {
        stub().willReturnInOrder(cancelled("run-stop"), result("run-next", "다음 답"));
        PendingQueueFixtures.queue(pendingRows, conversation.id(), "멈춘 글", true, QUEUED_AT);
        onceBeforeTurnCompletes(() -> chat.stop(dad, latestExecutionId()));

        chat.stream(dad, conversation.id(), "질문", null, event -> {
        });
        awaitIdle(conversation.id());

        assertThat(rowsOf(conversation)).extracting(PendingQueueFixtures.Row::held).containsExactly(true);
        assertThat(stub().received()).hasSize(1);
    }


    @Test
    @DisplayName("중지가 확정된 turn 이 예외로 끝나도 대기하던 글을 한 번만 보낸다")
    void sendsQueuedMessageOnceWhenStopConfirmedTurnEndsWithException() {
        onceBeforeTurnCompletes(() -> {
            pending.enqueue(dad, conversation.id(), "기다린 글");
            chat.stop(dad, latestExecutionId());
            throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "agent runtime is down");
        });

        assertThatCode(
            () -> chat.stream(dad, conversation.id(), "질문", null, event -> {
            }), ErrorCode.HERMES_UNAVAILABLE);
        awaitIdle(conversation.id());

        assertSentOnceAfterStop("기다린 글");
    }


    @Test
    @DisplayName("중지가 확정된 turn 이 실행 줄을 닫지 않는 예외로 끝나도 실행은 취소로 남고 대기하던 글을 한 번만 보낸다")
    void cancelsExecutionAndSendsQueuedMessageWhenStopConfirmedTurnEndsWithUnrecordedException() {
        AtomicReference<Long> executionId = new AtomicReference<>();
        onceBeforeTurnCompletes(() -> {
            pending.enqueue(dad, conversation.id(), "기다린 글");
            executionId.set(latestExecutionId());
            chat.stop(dad, executionId.get());
            // ApiException 이 아니라 실행 줄을 FAILED 로 적는 자리를 지나지 않는다.
            throw new IllegalStateException("완료를 기다리다 끊겼다");
        });

        assertThatThrownBy(() -> chat.stream(dad, conversation.id(), "질문", null, event -> {
        }))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("완료를 기다리다 끊겼다");
        awaitIdle(conversation.id());

        assertThat(executions.findById(executionId.get()).orElseThrow().status())
            .as("중지를 확정한 실행 줄")
            .isEqualTo(ExecutionStatus.CANCELLED);
        assertSentOnceAfterStop("기다린 글");
    }


    @Test
    @DisplayName("멈춘 대기 줄에 더한 글도 멈춘 채로 들어가고 turn 이 열리지 않는다")
    void addsHeldRowToHeldQueueWithoutOpeningTurn() {
        PendingQueueFixtures.queue(pendingRows, conversation.id(), "멈춘 글", true, QUEUED_AT);

        PendingQueue queued = pending.enqueue(dad, conversation.id(), "새 글");
        awaitIdle(conversation.id());

        assertThat(queued.held()).isTrue();
        assertThat(rowsOf(conversation)).extracting(PendingQueueFixtures.Row::held).containsExactly(true, true);
        assertThat(stub().received()).isEmpty();
    }


    @Test
    @DisplayName("가득 차 멈춘 줄에도 서버의 마침 글은 들어가 혼자 먼저 나가고, 사람의 글은 멈춘 채 남는다")
    void sendsFinishTextAloneFromFullHeldQueue() {
        for (int i = 0; i < 5; i++) {
            PendingQueueFixtures.queue(pendingRows, conversation.id(), "멈춘 글 " + i, true, QUEUED_AT);
        }

        pending.afterAppend(pending.appendFinish(dad, conversation.id(), "마침 글", 7L, false));
        awaitIdle(conversation.id());

        assertThat(stub().received()).singleElement().satisfies(sent -> assertThat(sent.input()).endsWith("마침 글").doesNotContain("멈춘 글"));
        assertThat(rowsOf(conversation)).hasSize(5).extracting(PendingQueueFixtures.Row::held).containsOnly(true);
    }


    @Test
    @DisplayName("같은 질문 카드의 답 둘이 동시에 대기 줄에 들어와도 하나만 그 카드의 일을 잇는다")
    void followsCardOnceForConcurrentAnswers() throws InterruptedException {
        ChatMessage card = messages.save(ChatMessage.fromAssistant(conversation.id(),
            "<ask>\n<question header=\"가게\">어디서 살까요?</question>\n<option>마트</option>\n<option>시장</option>\n</ask>", 7L, Instant.now()));
        TurnHandle running = turns.open(dad.id(), conversation.id());
        try {
            List<Thread> windows = new ArrayList<>();
            for (String answer : List.of("가게: 마트", "가게: 시장")) {
                windows.add(Thread.ofVirtual().start(() -> pending.enqueue(dad, conversation.id(), answer, true, card.id(), PlanEdit.NONE,
                    TextSource.PERSON, null, card.id())));
            }
            for (Thread window : windows) {
                window.join(WAIT_LIMIT.toMillis());
            }

            assertThat(pendingRows.read(conversation.id()).items()).extracting(item -> item.followed().executionId())
                .containsExactly(7L, null);
        } finally {
            pendingRows.change(conversation.id(), queue -> queue.without(queue.ids()));
            turns.close(running);
        }
    }


    @Test
    @DisplayName("줄을 멈추면 기다리던 마침 글도 먼저 나가지 않고 「보내기」 를 기다린다")
    void holdClearsSendFirst() {
        TurnHandle running = turns.open(dad.id(), conversation.id());
        try {
            pending.afterAppend(pending.appendFinish(dad, conversation.id(), "마침 글", 7L, false));
            pendingRows.hold(conversation.id(), true);
        } finally {
            turns.close(running);
        }
        awaitIdle(conversation.id());

        assertThat(stub().received()).isEmpty();
        assertThat(pendingRows.read(conversation.id()).items()).singleElement()
            .extracting(PendingMessage::followed).isEqualTo(new Followed(7L, true, false));
    }


    @Test
    @DisplayName("앞 turn 이 실패로 끝나도 대기 메시지는 간다")
    void sendsQueuedMessageAfterFailedTurn() throws InterruptedException {
        stub().willAnswer(command -> {
            if (command.input().endsWith("실패할 질문")) {
                throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "agent runtime is down");
            }
            return result("run-next", "다음 답");
        });
        AtomicReference<ErrorCode> failure = new AtomicReference<>();
        Thread running = startHeldTurn("실패할 질문", failure);
        pending.enqueue(dad, conversation.id(), "기다린 글");

        stub().releaseSubmits();
        running.join(WAIT_LIMIT.toMillis());
        awaitIdle(conversation.id());

        assertThat(failure.get()).as("앞 turn 의 실패").isEqualTo(ErrorCode.HERMES_UNAVAILABLE);
        assertThat(stub().received()).hasSize(2);
        assertThat(stub().received().get(1).input()).endsWith("기다린 글");
        assertThat(rowsOf(conversation)).isEmpty();
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id()))
            .extracting(ChatMessage::role)
            .containsExactly(MessageRole.USER, MessageRole.USER, MessageRole.ASSISTANT);
    }


    @Test
    @DisplayName("더한 뒤 에이전트가 꺼지면 대기 줄을 멈춰 두고 오류를 알리며 turn 을 되풀이해 열지 않는다")
    void holdsQueueAndReportsErrorWhenAgentDisabledAfterEnqueue() {
        TurnHandle running = turns.open(dad.id(), conversation.id());
        List<ChatEvent> received = new CopyOnWriteArrayList<>();
        Runnable unsubscribe = hub.subscribe(conversation.id(), received::add);
        try {
            pending.enqueue(dad, conversation.id(), "기다린 글");
            chief.changeAccess(false, chief.visibility(), chief.ownerUserId());
            agents.save(chief);

            turns.close(running);
            awaitUntil("오류 사건", () -> received.stream().anyMatch(event -> "error".equals(event.type())));
            awaitIdle(conversation.id());
        } finally {
            unsubscribe.run();
        }

        assertThat(rowsOf(conversation)).extracting(PendingQueueFixtures.Row::held).containsExactly(true);
        assertThat(received.stream().filter(event -> "error".equals(event.type())))
            .as("같은 실패를 되풀이하지 않아 오류는 하나다")
            .singleElement()
            .satisfies(error -> assertThat(error.code()).isEqualTo(ErrorCode.AGENT_DISABLED.name()));
        assertThat(received).extracting(ChatEvent::type).containsSubsequence("pending", "error", "pending");
        assertThat(stub().received()).as("Hermes 에 보낸 것").isEmpty();
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id())).isEmpty();
    }


    @Test
    @DisplayName("지난 카드 둘의 답과 입력창 글이 한 차례로 가고 글마다 가리킨 답 전문이 각자 구역으로 들며 경계에 번호가 남는다")
    void cardAnswersCarryTheirOwnQuotedAnswers() {
        ChatMessage first = messages.save(ChatMessage.fromAssistant(conversation.id(), "장보기 목록을 정리할게요.\n<ask>\n<question header=\"가게\">어디서 살까요?</question>\n</ask>", null, Instant.now()));
        ChatMessage second = messages.save(ChatMessage.fromAssistant(conversation.id(), "여행 일정을 짤게요.\n<ask>\n<question header=\"날짜\">언제 갈까요?</question>\n</ask>", null, Instant.now()));
        TurnHandle running = turns.open(dad.id(), conversation.id());
        try {
            pending.enqueue(dad, conversation.id(), "가게: 마트", false, first.id());
            pending.enqueue(dad, conversation.id(), "날짜: 토요일", false, second.id());
            PendingQueue queued = pending.enqueue(dad, conversation.id(), "그리고 우산도 챙겨 줘");
            assertThat(queued.items()).extracting(PendingMessage::replyMessageId).containsExactly(first.id(), second.id(), null);
        } finally {
            turns.close(running);
        }
        awaitIdle(conversation.id());

        assertThat(stub().received()).hasSize(1);
        String input = stub().received().getFirst().input();
        assertThat(input).contains("\"가게: 마트\" 를 보냈다", "장보기 목록을 정리할게요.", "\"날짜: 토요일\" 를 보냈다", "여행 일정을 짤게요.");
        assertThat(input.indexOf("장보기 목록을 정리할게요.")).isLessThan(input.indexOf("여행 일정을 짤게요."));
        assertThat(input).endsWith("가게: 마트\n\n날짜: 토요일\n\n그리고 우산도 챙겨 줘");
        ChatMessage question = messages.findByConversationIdOrderByIdAsc(conversation.id()).stream()
            .filter(message -> message.role() == MessageRole.USER)
            .findFirst()
            .orElseThrow();
        assertThat(question.reply()).as("합친 질문 줄 하나의 답장으로 두지 않는다").isNull();
        assertThat(question.sentParts().parts()).extracting(SentParts.Part::replyMessageId).containsExactly(first.id(), second.id(), null);
    }


    @Test
    @DisplayName("다른 대화의 메시지를 가리킨 대기 글은 받지 않는다")
    void rejectsReplyToAnotherConversation() {
        Conversation other = conversations.save(Conversation.startedForRoom(dad.id(), "다른 대화", chief.id(), Instant.now()));
        ChatMessage elsewhere = messages.save(ChatMessage.fromAssistant(other.id(), "다른 대화의 답", null, Instant.now()));

        assertThatCode(() -> pending.enqueue(dad, conversation.id(), "가게: 마트", false, elsewhere.id()), ErrorCode.MESSAGE_NOT_FOUND);
        assertThat(rowsOf(conversation)).isEmpty();
    }


    @Test
    @DisplayName("남의 대화에는 더하지도 읽지도 못한다")
    void rejectsQueueingAndReadingOthersConversation() {
        CurrentUser mom = signedUp("mom@example.com", "mom");

        assertThatCode(() -> pending.enqueue(mom, conversation.id(), "글"), ErrorCode.CONVERSATION_NOT_FOUND);
        assertThatCode(() -> pending.queue(mom, conversation.id()), ErrorCode.CONVERSATION_NOT_FOUND);

        assertThat(rowsOf(conversation)).isEmpty();
    }


    @Test
    @DisplayName("기동 확인은 멈추지 않은 대기 메시지를 보내고 멈춘 대기 줄은 그대로 둔다")
    void startupDispatchSendsReadyQueueAndLeavesHeldQueue() {
        Conversation heldConversation = conversations.save(Conversation.startedForRoom(dad.id(), "멈춘 대화", chief.id(), Instant.now()));
        PendingQueueFixtures.queue(pendingRows, conversation.id(), "기동 뒤에 갈 글", false, QUEUED_AT);
        PendingQueueFixtures.queue(pendingRows, heldConversation.id(), "멈춘 글", true, QUEUED_AT);

        dispatcher.dispatchAfterStartup();
        awaitIdle(conversation.id());
        awaitIdle(heldConversation.id());

        assertThat(stub().received()).hasSize(1);
        assertThat(stub().received().getFirst().input()).endsWith("기동 뒤에 갈 글");
        assertThat(rowsOf(conversation)).isEmpty();
        assertThat(rowsOf(heldConversation))
            .extracting(PendingQueueFixtures.Row::content)
            .containsExactly("멈춘 글");
        assertThat(messages.findByConversationIdOrderByIdAsc(heldConversation.id()))
            .isEmpty();
    }


    @Test
    @DisplayName("대화를 지우면 그 대화의 대기 행도 지운다")
    void deletesQueuedRowsWithConversation() {
        // 지울 수 있는 것은 보관함 대화다. 배포 전에 쌓인 대기 행이 남은 지난 대화를 지운다.
        Conversation archived = conversations.save(Conversation.startedBy(dad.id(), "지난 대화", chief.id(), Instant.now()));
        Conversation other = conversations.save(Conversation.startedForRoom(dad.id(), "다른 대화", chief.id(), Instant.now()));
        PendingQueueFixtures.queue(pendingRows, archived.id(), "지워질 글", true, QUEUED_AT);
        PendingQueueFixtures.queue(pendingRows, other.id(), "남을 글", true, QUEUED_AT);

        chat.delete(dad, archived.id());

        assertThat(rowsOf(archived)).isEmpty();
        assertThat(rowsOf(other)).hasSize(1);
    }


    private static void assertThatCode(ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call)
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(expected);
    }


    private List<PendingQueueFixtures.Row> rowsOf(Conversation target) {
        return PendingQueueFixtures.rows(pendingRows, target.id());
    }


    private Thread startHeldTurn(String text) {
        return startHeldTurn(text, new AtomicReference<>());
    }


    /**
     * 대역 Hermes 의 제출에서 붙잡힌 turn 을 다른 스레드에서 돌린다. 제출에 닿아 turn 잠금이 잡힌 뒤에 돌아온다.
     *
     * @param failure 그 turn 이 실패로 끝나면 오류 코드를 담는다
     */
    private Thread startHeldTurn(String text, AtomicReference<ErrorCode> failure) {
        stub().holdSubmits();
        Thread running = Thread.ofVirtual().start(() -> {
            try {
                chat.stream(dad, conversation.id(), text, null, event -> {
                });
            } catch (ApiException ex) {
                failure.set(ex.code());
            }
        });
        awaitUntil("앞 turn 의 제출", () -> !stub().received().isEmpty());
        return running;
    }


    /** 앞 turn 이 완료를 기다리기 직전에 {@code action} 을 한 번만 돌린다. 이어서 열린 turn 에서는 돌리지 않는다. */
    private void onceBeforeTurnCompletes(Runnable action) {
        AtomicBoolean done = new AtomicBoolean();
        stub().beforeAwait(() -> {
            if (done.compareAndSet(false, true)) {
                action.run();
            }
        });
    }


    /** 앞 질문 다음에 대기하던 글이 사용자 메시지 하나와 실행 하나로만 갔고, 줄은 비어 화면이 다시 읽어도 대기 글이 없다. */
    private void assertSentOnceAfterStop(String text) {
        assertThat(stub().received()).as("앞 질문과 대기하던 글").hasSize(2);
        assertThat(stub().received().get(1).input()).endsWith(text);
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id()))
            .filteredOn(message -> message.role() == MessageRole.USER)
            .extracting(ChatMessage::content)
            .containsExactly("질문", text);
        PendingQueue queue = pending.queue(dad, conversation.id());
        assertThat(queue.items()).isEmpty();
        assertThat(queue.held()).isFalse();
        assertThat(turns.markOf(conversation.id()).running()).isFalse();
    }


    private Long latestExecutionId() {
        return executions
            .findByUserIdOrderByIdDesc(dad.id(), PageRequest.of(0, 1))
            .getFirst()
            .id();
    }


    private static long pendingEventsIn(List<ChatEvent> events) {
        return events.stream().filter(event -> "pending".equals(event.type())).count();
    }


    private CurrentUser signedUp(String email, String name) {
        AppUser user = users.save(AppUser.of(email, name, 1L, UserRole.MEMBER));
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private static Agent agent(String code, String name, Long ownerId) {
        return Agent.of(
            code,
            name,
            code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            ownerId);
    }


    private static HermesRunResult result(String runId, String output) {
        return HermesRunResult.of(runId, "session", "completed", output, "model", "provider", TokenUsage.empty());
    }


    private static HermesRunResult cancelled(String runId) {
        return HermesRunResult.of(runId, "session", "cancelled", "절반", "model", "provider", TokenUsage.empty());
    }


    private void awaitAllIdle() {
        conversations.findAll().forEach(it -> awaitIdle(it.id()));
    }


    /** 그 대화에 도는 turn 이 없어질 때까지 기다린다. 제한 시간을 넘으면 실패한다. */
    private void awaitIdle(Long conversationId) {
        awaitUntil(
            "대화 " + conversationId + " 의 turn 종료",
            () -> !turns.markOf(conversationId).running());
    }


    private static void awaitUntil(String what, BooleanSupplier condition) {
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                fail("%s 을(를) %s 안에 보지 못했다", what, WAIT_LIMIT);
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                fail("기다리는 중에 끊겼다");
            }
        }
    }
}
