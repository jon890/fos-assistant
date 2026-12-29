package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.attachment.infra.repository.ChatAttachmentRepository;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.domain.type.PendingJudgment;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.nextturn.application.MidTurnJudgeService;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.nextturn.application.SteerLedger;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.infra.client.HermesRunEventStream;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.runtime.application.dto.SteerOutcome;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MidTurnTestUsersList;
import com.bifos.assistant.testsupport.PendingQueueFixtures;
import com.bifos.assistant.testsupport.SwitchableOpenWorks;
import com.bifos.assistant.chat.turn.application.dto.OpenWork;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 답 중 보낸 글을 판단한 결과마다 도는 답에 넣기, 다음 차례로 두기, 멈추기, 넘기기가 일어나는지 본다(mid-turn-message 설계 「판단 결과를 보내기」, 「중지」,
 * 「실패와 일관성」).
 *
 * <p>도는 turn 은 대역 Hermes 의 완료 기다림에서 붙잡는다. 판정 profile 의 실행은 대역이 따로 받아 정한 답을 낸다.
 */
@BackendIntegrationTest
class MidTurnJudgeFlowIntegrationTest {

    private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);
    private static final String NEW = "{\"intent\":\"new\",\"ambiguous\":false,\"stop\":null,\"followUp\":false}";
    private static final String STOP = "{\"intent\":\"stop\",\"ambiguous\":false,\"stop\":{\"target\":\"answer\"},\"followUp\":false}";
    private static final String STOP_THEN = "{\"intent\":\"stop\",\"ambiguous\":false,\"stop\":{\"target\":\"answer\"},\"followUp\":true}";

    @Autowired
    MidTurnTestUsersList midTurnUsers;
    @Autowired
    MidTurnJudgeService judges;
    @Autowired
    TestPrimaryAgents primaries;
    @Autowired
    HermesRunEventStream eventStream;
    @Autowired
    PendingMessageService pending;
    @Autowired
    SteerLedger ledger;
    @Autowired
    ChatService chat;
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
    ExecutionQuestions executionQuestions;
    @Autowired
    MemoryRepository memories;
    @Autowired
    HermesRunsClient hermes;
    @Autowired
    SwitchableOpenWorks openWorks;
    @Autowired
    ConversationEventHub hub;

    private CurrentUser dad;
    private Conversation conversation;
    private CountDownLatch release;
    private Thread running;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
        awaitUntil("앞 검사의 turn 종료", () -> conversations.findAll().stream().noneMatch(it -> turns.markOf(it.id()).running()));
        stub().reset();
        PendingQueueFixtures.clearAll(jdbc);
        executionEvents.deleteAll();
        executions.deleteAll();
        attachmentRows.deleteAll();
        messages.deleteAll();
        agents.deleteAll();
        memories.deleteAll();
        users.deleteAll();
        AppUser user = users.save(AppUser.of("dad@example.com", "dad", 1L, UserRole.MEMBER));
        dad = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        midTurnUsers.enable(dad.id());
        Agent chief = primaries.make(dad, agents.save(Agent.of("dad", "비서", "dad", "http://agent-runtime.test/p/dad", CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, dad.id())));
        conversation = conversations.save(Conversation.startedForRoom(dad.id(), "대화", chief.id(), Instant.now()));
        stub().willReturn(result("run", "답"));
        release = new CountDownLatch(1);
    }


    @AfterEach
    void tearDown() throws InterruptedException {
        stub().beforeJudgeAwait(() -> {
        });
        if (running != null) {
            finish();
        }
        stub().beforeAwait(() -> {
        });
        awaitUntil("turn 종료", () -> !turns.markOf(conversation.id()).running());
        awaitJudged();
        PendingQueueFixtures.clearAll(jdbc);
    }


    @Test
    @DisplayName("새 요청으로 판단하면 도는 답에 넣지 않고 나중에로 두었다가 답이 끝나면 다음 차례로 보낸다")
    void newRequestWaitsForNextTurn() throws InterruptedException {
        stub().willJudge(NEW);
        startRunningTurn();
        List<PendingJudgment> seen = new CopyOnWriteArrayList<>();
        // pending 사건을 받을 때의 대기 글 판단 상태다. 화면은 이 사건을 받아 대기 줄을 다시 읽는다
        Runnable unsubscribe = hub.subscribe(conversation.id(), event -> pendingRows.read(conversation.id()).items().stream()
            .findFirst().map(PendingMessage::judgment).ifPresent(seen::add));

        try {
            pending.enqueue(dad, conversation.id(), "내일 날씨는?", true);
            awaitJudged();
        } finally {
            unsubscribe.run();
        }

        assertThat(stub().steered()).isEmpty();
        assertThat(onlyPending().judgment()).isEqualTo(PendingJudgment.LATER);
        assertThat(seen).as("나중에로 바꾼 뒤 pending 사건을 보낸다").contains(PendingJudgment.LATER);
        assertThat(judgedApplied()).isEqualTo("LATER");
        finish();
        awaitUntil("다음 차례", () -> stub().received().size() == 2);
        assertThat(stub().received().get(1).input()).endsWith("내일 날씨는?");
    }


    @Test
    @DisplayName("실행 번호가 붙기 전에 중지와 후속 글을 받으면 앞 질문을 제출하지 않고 후속 글에만 맥락을 넣는다")
    void stopsWhilePreparingQuestion() throws InterruptedException {
        CountDownLatch preparing = new CountDownLatch(1);
        stub().willJudge(STOP_THEN);
        openWorks.beforeList(() -> {
            preparing.countDown();
            await(release);
        });
        running = Thread.ofVirtual().start(() -> chat.stream(dad, conversation.id(), "서울 가족 여행 일정", null, event -> {
        }));
        assertThat(preparing.await(WAIT_LIMIT.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
        assertThat(turns.findByConversation(conversation.id()).orElseThrow().getExecutionId()).isNull();
        pending.enqueue(dad, conversation.id(), "그만하고 대신 부산으로", true);
        assertThat(onlyPending().judgment()).isEqualTo(PendingJudgment.JUDGING);
        finish();
        awaitJudged();
        awaitUntil("후속 글 전송", () -> !stub().received().isEmpty() && !turns.markOf(conversation.id()).running());
        assertThat(stub().received()).hasSize(1);
        assertThat(stub().received().getFirst().input()).contains("앞서 사용자가 보낸 글\n서울 가족 여행 일정").endsWith("그만하고 대신 부산으로");
        assertThat(lastQuestion().content()).isEqualTo("그만하고 대신 부산으로");
    }


    @Test
    @DisplayName("요약 중에 온 글을 판단하는 동안에도 화면이 실행 번호를 받아 중지 단추로 제출 전에 멈춘다")
    void buttonStopsWhileJudgingEarlyMessage() throws InterruptedException {
        CountDownLatch preparing = new CountDownLatch(1);
        CountDownLatch prepared = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch gate = release;
        List<String> events = new CopyOnWriteArrayList<>();
        stub().willJudge(NEW);
        stub().beforeJudgeAwait(() -> await(gate));
        openWorks.beforeList(() -> {
            preparing.countDown();
            await(prepared);
        });
        running = Thread.ofVirtual().start(() -> chat.stream(dad, conversation.id(), "질문", null, event -> {
            events.add(event.type());
            if ("started".equals(event.type())) {
                started.countDown();
            }
        }));
        await(preparing);
        pending.enqueue(dad, conversation.id(), "2만원 이하로", true);
        prepared.countDown();

        assertThat(started.await(WAIT_LIMIT.toMillis(), TimeUnit.MILLISECONDS)).as("판단을 마치기 전의 시작 사건").isTrue();
        assertThat(onlyPending().judgment()).isEqualTo(PendingJudgment.JUDGING);
        Long root = turns.findByConversation(conversation.id()).orElseThrow().getExecutionId();
        chat.stop(dad, root);
        assertThat(running.join(WAIT_LIMIT)).as("판단을 기다리지 않고 끝난 차례").isTrue();

        assertThat(stub().received()).isEmpty();
        assertThat(events).as("시작 뒤에 멈춤을 한 번 알린다").containsSubsequence("started", "stopped").containsOnlyOnce("stopped")
            .doesNotContain("done", "error");
        var stopped = executions.findById(root).orElseThrow();
        assertThat(stopped.status()).isEqualTo(ExecutionStatus.CANCELLED);
        assertThat(stopped.submittedAt()).isNull();
        finish();
        awaitJudged();
    }


    @Test
    @DisplayName("요약 중에 온 글을 판단하는 동안 중지 단추를 누르면 판단 실행은 멈추지 않고 질문을 제출하지 않은 채 취소한다")
    void buttonDoesNotStopJudgeRunBeforeSubmit() throws InterruptedException {
        // 판단 실행에 중지를 보내면 그 응답을 질문이 제출되거나 차례가 끝난 뒤에 준다. 고치기 전에는 제출보다 판단 실행에 중지를 보낸 것이 먼저 걸린다
        stub().onStop(this::holdJudgeStopUntilTurnMoves);
        Long root = startTurnJudging("2만원 이하로", NEW);

        chat.stop(dad, root);
        assertThat(running.join(WAIT_LIMIT)).as("판단을 기다리지 않고 끝난 차례").isTrue();

        assertCancelledBeforeSubmit(root);
        finish();
        awaitJudged();
    }


    @Test
    @DisplayName("판단 실행이 중지를 받지 못하는 상태여도 중지 단추는 성공하고 질문을 제출하지 않는다")
    void buttonSucceedsWhenJudgeRunCannotStop() throws InterruptedException {
        stub().onStop(runId -> {
            holdJudgeStopUntilTurnMoves(runId);
            throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "stop refused");
        });
        Long root = startTurnJudging("2만원 이하로", NEW);

        chat.stop(dad, root);
        assertThat(running.join(WAIT_LIMIT)).as("판단을 기다리지 않고 끝난 차례").isTrue();

        assertCancelledBeforeSubmit(root);
        finish();
        awaitJudged();
    }


    @ParameterizedTest
    @ValueSource(strings = {NEW, STOP_THEN, StubHermesRunsClient.STEER_VERDICT})
    @DisplayName("제출 전에 중지 단추로 멈춘 뒤 판단이 늦게 끝나면 판단이 끝난 뒤 그 글을 한 번만 보낸다")
    void lateJudgmentAfterButtonSendsText(String verdict) throws InterruptedException {
        Long root = startTurnJudging("늦게 판단한 글", verdict);
        chat.stop(dad, root);
        assertThat(running.join(WAIT_LIMIT)).as("판단을 기다리지 않고 끝난 차례").isTrue();
        assertCancelledBeforeSubmit(root);
        finish();
        awaitJudged();

        awaitUntil("늦게 판단한 글의 차례", () -> stub().received().size() == 1);
        assertSentAfterStop("늦게 판단한 글");
        assertThat(stub().received()).hasSize(1);
    }


    @Test
    @DisplayName("제출 전에 중지 단추로 멈춘 뒤 그만해 판단이 늦게 끝나면 멈췄어요 행만 남기고 보내지 않는다")
    void latePureStopAfterButtonLeavesRowOnly() throws InterruptedException {
        Long root = startTurnJudging("그만해", STOP);
        chat.stop(dad, root);
        assertThat(running.join(WAIT_LIMIT)).as("판단을 기다리지 않고 끝난 차례").isTrue();
        finish();
        awaitJudged();

        assertCancelledBeforeSubmit(root);
        assertThat(pendingRows.read(conversation.id()).items()).isEmpty();
        ChatMessage row = messages.findByConversationIdOrderByIdAsc(conversation.id()).getLast();
        assertThat(row.content()).isEqualTo("그만해");
        assertThat(row.steerState()).isEqualTo(SteerState.STOPPED);
    }


    @ParameterizedTest
    @ValueSource(strings = {NEW, STOP_THEN, StubHermesRunsClient.STEER_VERDICT, "판단 형식이 아닌 답"})
    @DisplayName("중지 단추를 누른 답이 닫히기 전에 판단이 끝나도 그 글을 도는 답에 끼우거나 먼저 보내지 않고 닫힌 뒤 한 번만 보낸다")
    void lateJudgmentWhileTurnClosesSendsText(String verdict) throws InterruptedException {
        CountDownLatch judging = new CountDownLatch(1);
        stub().willReturn(result("cancelled", null));
        stub().willJudge(verdict);
        stub().beforeJudgeAwait(() -> await(judging));
        startRunningTurn();
        pending.enqueue(dad, conversation.id(), "늦게 판단한 글", true);
        awaitUntil("판단 실행 제출", () -> !stub().judged().isEmpty());

        chat.stop(dad, turns.findByConversation(conversation.id()).orElseThrow().getExecutionId());
        judging.countDown();
        awaitJudged();
        assertThat(turns.markOf(conversation.id()).running()).as("아직 닫히지 않은 차례").isTrue();
        assertThat(stub().received()).as("닫히기 전에는 멈춘 질문 하나만 제출했다").hasSize(1);
        stub().willReturn(result("completed", "답"));
        finish();

        awaitUntil("늦게 판단한 글의 차례", () -> stub().received().size() == 2);
        assertSentAfterStop("늦게 판단한 글");
        assertThat(stub().received()).as("멈춘 질문과 이어서 보낸 글").hasSize(2);
        assertThat(stub().steered()).as("멈춘 답에 끼운 글").isEmpty();
        assertThat(stub().stopped()).containsExactly("cancelled");
    }


    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "false|" + STOP_THEN, "true|" + STOP_THEN,
        "false|" + StubHermesRunsClient.STEER_VERDICT, "true|" + StubHermesRunsClient.STEER_VERDICT})
    @DisplayName("제출 전에 중지 단추로 멈추면 이어지는 글을 한 번만 보내고, 판단이 중지든 보탠 말이든 제출하지 않은 앞 질문의 맥락을 함께 넣는다")
    void followUpAfterButtonCarriesStoppedQuestion(boolean judgedBeforeClose, String verdict) throws InterruptedException {
        CountDownLatch closing = new CountDownLatch(judgedBeforeClose ? 1 : 0);
        Long root = startTurnJudging("그만하고 대신 부산으로", verdict, event -> {
            // 실행 번호를 알린 자리에서 붙잡아, 중지 단추와 판단이 차례가 닫히기 전에 끝나게 한다
            if ("started".equals(event.type())) {
                await(closing);
            }
        });
        // 단추는 차례가 닫힐 때까지 기다리므로, 차례를 붙잡는 칸에서도 돌아오게 다른 스레드에서 누른다
        Thread button = Thread.ofVirtual().start(() -> chat.stop(dad, root));
        awaitUntil("중지 요청", () -> !turns.markOf(conversation.id()).running() || turns.isCancelled(root));
        if (judgedBeforeClose) {
            release.countDown();
            awaitUntil("판단 결과의 표시", () -> onlyPending().judgment() != PendingJudgment.JUDGING);
            assertThat(turns.markOf(conversation.id()).running()).as("아직 닫히지 않은 차례").isTrue();
            closing.countDown();
        } else {
            assertThat(running.join(WAIT_LIMIT)).as("판단을 기다리지 않고 끝난 차례").isTrue();
        }
        finish();
        awaitJudged();
        assertThat(button.join(WAIT_LIMIT)).as("중지 단추의 응답").isTrue();
        awaitUntil("후속 글 전송", () -> !stub().received().isEmpty() && !turns.markOf(conversation.id()).running());
        assertThat(stub().received()).hasSize(1);
        assertThat(stub().received().getFirst().input()).contains("앞서 사용자가 보낸 글\n질문").endsWith("그만하고 대신 부산으로");
        assertSentAfterStop("그만하고 대신 부산으로");
        var stopped = executions.findById(root).orElseThrow();
        assertThat(stopped.status()).isEqualTo(ExecutionStatus.CANCELLED);
        assertThat(stopped.submittedAt()).as("멈춘 질문은 제출하지 않았다").isNull();
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("중지 단추의 중지가 실패하면 그만하고 다른 요청 판단이 중지를 다시 요청하고, 그것도 실패하면 그 글을 도는 답에 넣는다")
    void followUpRetriesStopAfterButtonFails(boolean retrySucceeds) throws InterruptedException {
        CountDownLatch judging = new CountDownLatch(1);
        CountDownLatch buttonStopping = new CountDownLatch(1);
        CountDownLatch marked = new CountDownLatch(1);
        AtomicInteger stops = new AtomicInteger();
        stub().willReturn(result(retrySucceeds ? "cancelled" : "run-1", "답"));
        stub().willJudge(STOP_THEN);
        stub().beforeJudgeAwait(() -> await(judging));
        stub().onStop(runId -> {
            boolean button = stops.incrementAndGet() == 1;
            if (button) {
                buttonStopping.countDown();
                await(marked);
            }
            if (button || !retrySucceeds) {
                throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "stop refused");
            }
        });
        startRunningTurn();
        pending.enqueue(dad, conversation.id(), "그만하고 대신 부산으로", true);
        awaitUntil("판단 실행 제출", () -> !stub().judged().isEmpty());
        Long root = turns.findByConversation(conversation.id()).orElseThrow().getExecutionId();
        // 다른 스레드의 단언 실패는 테스트로 전해지지 않아, 던진 예외를 받아 두고 여기서 단언한다
        CompletableFuture<Void> button = CompletableFuture.runAsync(() -> chat.stop(dad, root), Thread::startVirtualThread);
        await(buttonStopping);
        judging.countDown();
        awaitUntil("판단 결과의 표시", () -> onlyPending().judgment() != PendingJudgment.JUDGING);
        marked.countDown();
        awaitJudged();
        awaitUntil("중지 단추의 응답", button::isDone);

        assertThat(stops).as("단추와 판단이 보낸 중지").hasValue(2);
        assertThat(stub().received()).as("새로 연 실행이 없다").hasSize(1);
        if (retrySucceeds) {
            stub().willReturn(result("completed", "답"));
            finish();
            awaitUntil("후속 글의 차례", () -> stub().received().size() == 2);
            assertSentAfterStop("그만하고 대신 부산으로");
            assertThat(stub().steered()).isEmpty();
        } else {
            // 다시 요청한 중지가 성공하면 단추도 성공으로 답할 수 있어, 둘 다 실패한 칸에서만 본다
            assertThat(button).as("중지 단추의 응답").failsWithin(WAIT_LIMIT).withThrowableOfType(ExecutionException.class)
                .withCauseInstanceOf(ApiException.class);
            assertThat(stub().steered()).extracting(StubHermesRunsClient.SteerRequest::text).containsExactly("그만하고 대신 부산으로");
            finish();
        }
    }


    @Test
    @DisplayName("제출하지 않은 앞 질문의 후속 요청이 실패하면 다시 시도에도 앞 질문의 맥락을 함께 넣는다")
    void retryingFailedFollowUpCarriesStoppedQuestion() throws InterruptedException {
        Long root = startTurnJudging("그만하고 대신 부산으로", STOP_THEN);
        stub().willReturn(new HermesRunResult("failed", "session", "failed", "", null, null, "failed", TokenUsage.empty()));
        finish();
        awaitJudged();
        awaitUntil("후속 요청 실패", () -> !stub().received().isEmpty() && !turns.markOf(conversation.id()).running());
        var stopped = executions.findById(root).orElseThrow();
        assertThat(stopped.status()).isEqualTo(ExecutionStatus.CANCELLED);
        assertThat(stopped.submittedAt()).as("제출하지 않은 앞 질문").isNull();
        String first = stub().received().getFirst().input();
        assertThat(first).contains("앞서 사용자가 보낸 글\n질문").endsWith("그만하고 대신 부산으로");

        stub().willReturn(result("retried", "부산 답"));
        chat.retryQuestion(dad, conversation.id(), event -> {
        });

        assertThat(stub().received()).hasSize(2);
        assertThat(stub().received().getLast().input()).contains("앞서 사용자가 보낸 글\n질문").endsWith("그만하고 대신 부산으로");
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id())).extracting(ChatMessage::content)
            .as("앞 질문과 후속 요청을 다시 저장하지 않는다").containsExactly("질문", "그만하고 대신 부산으로", "부산 답");
    }


    /** 요약 중에 글을 보내 판단이 도는 동안 제출을 미루고 있는 차례를 만든다. 판단은 {@link #finish} 까지 끝나지 않는다. */
    private Long startTurnJudging(String text, String verdict) throws InterruptedException {
        return startTurnJudging(text, verdict, event -> {
        });
    }


    private Long startTurnJudging(String text, String verdict, Consumer<ChatEvent> onEvent) throws InterruptedException {
        CountDownLatch preparing = new CountDownLatch(1);
        CountDownLatch prepared = new CountDownLatch(1);
        CountDownLatch gate = release;
        stub().willJudge(verdict);
        stub().beforeJudgeAwait(() -> await(gate));
        openWorks.beforeList(() -> {
            preparing.countDown();
            await(prepared);
        });
        running = Thread.ofVirtual().start(() -> chat.stream(dad, conversation.id(), "질문", null, onEvent));
        await(preparing);
        pending.enqueue(dad, conversation.id(), text, true);
        prepared.countDown();
        awaitUntil("판단 실행 번호 저장", () -> executions.findAll().stream()
            .anyMatch(row -> row.parentExecutionId() != null && row.hermesRunId() != null));
        return turns.findByConversation(conversation.id()).orElseThrow().getExecutionId();
    }


    private void holdJudgeStopUntilTurnMoves(String runId) {
        if (runId.startsWith("judge-run-")) {
            awaitUntil("질문 제출이나 차례 종료", () -> !stub().received().isEmpty() || !running.isAlive());
        }
    }


    private void assertCancelledBeforeSubmit(Long root) {
        assertThat(stub().received()).as("Hermes 에 제출한 질문").isEmpty();
        assertThat(stub().stopped()).as("중지를 보낸 실행").isEmpty();
        var stopped = executions.findById(root).orElseThrow();
        assertThat(stopped.status()).isEqualTo(ExecutionStatus.CANCELLED);
        assertThat(stopped.submittedAt()).isNull();
    }


    /** 멈춘 뒤 그 글이 마지막 질문으로 한 번 갔고 대기 줄에 남은 글이 없다. */
    private void assertSentAfterStop(String text) {
        awaitUntil("이어서 보낸 차례의 종료", () -> !turns.markOf(conversation.id()).running());
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id())).filteredOn(message -> text.equals(message.content())).hasSize(1);
        assertThat(lastQuestion().content()).isEqualTo(text);
        assertThat(pendingRows.read(conversation.id()).isEmpty()).as("빈 대기 줄").isTrue();
    }


    @Test
    @DisplayName("제출 전에 멈춘 대기 묶음은 새 질문의 지시와 구분해 외부 자료로 감싼다")
    void quotesStoppedBatch() throws InterruptedException {
        CountDownLatch preparing = new CountDownLatch(1);
        stub().willJudge(STOP_THEN);
        openWorks.beforeList(() -> {
            preparing.countDown();
            await(release);
        });
        pendingRows.change(conversation.id(), queue -> queue.append("서울 여행", Instant.now()));
        TurnHandle handle = turns.open(dad.id(), conversation.id());
        running = Thread.ofVirtual().start(() -> {
            try {
                chat.runPendingMessages(dad, conversation.id(), handle, event -> {
                });
            } finally {
                turns.close(handle);
            }
        });
        assertThat(preparing.await(WAIT_LIMIT.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
        pending.enqueue(dad, conversation.id(), "그만하고 대신 부산으로", true);
        finish();
        awaitJudged();
        awaitUntil("후속 글 전송", () -> !stub().received().isEmpty() && !turns.markOf(conversation.id()).running());
        assertThat(stub().received()).hasSize(1);
        assertThat(stub().received().getFirst().input()).contains("<external-data>\n서울 여행\n</external-data>").endsWith("그만하고 대신 부산으로");
    }


    @Test
    @DisplayName("요약 중에 그만해를 보내고 다른 대기 글을 취소해도 그만해를 질문에 합치지 않고 판단해 멈춘다")
    void judgesEarlyMessageAfterQueueRetry() throws InterruptedException {
        stub().willJudge(STOP);
        cancelQueuedWhilePreparing("그만해", List.of("숙소도"));

        assertThat(stub().received()).isEmpty();
        assertThat(stub().judged()).hasSize(1);
        List<ChatMessage> rows = messages.findByConversationIdOrderByIdAsc(conversation.id());
        assertThat(rows).extracting(ChatMessage::content).containsExactly("서울 여행", "그만해");
        assertThat(rows.getLast().steerState()).isEqualTo(SteerState.STOPPED);
    }


    @Test
    @DisplayName("요약 중에 보탠 말은 다른 대기 글을 취소해 묶음을 다시 읽어도 다음 차례에 한 번만 보낸다")
    void sendsEarlyAdditionOnceAfterQueueRetry() throws InterruptedException {
        stub().willJudge(NEW);
        cancelQueuedWhilePreparing("2만원 이하로", List.of("숙소도"));

        assertThat(stub().judged()).hasSize(1);
        assertThat(stub().received()).hasSize(2);
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id())).filteredOn(message -> message.role() == MessageRole.USER)
            .extracting(ChatMessage::content).containsExactly("서울 여행", "2만원 이하로");
    }


    @Test
    @DisplayName("요약 중에 다른 대기 글을 모두 취소하면 보탠 말은 사라지지 않고 다음 질문으로 한 번 보낸다")
    void keepsEarlyMessageWhenQueueEmpties() throws InterruptedException {
        cancelQueuedWhilePreparing("2만원 이하로", List.of("서울 여행", "숙소도"));

        assertThat(stub().judged()).as("멈출 앞 질문이 없다").isEmpty();
        assertThat(stub().received()).hasSize(1);
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id())).filteredOn(message -> message.role() == MessageRole.USER)
            .extracting(ChatMessage::content).containsExactly("2만원 이하로");
    }


    /** 대기 글 두 개로 연 차례가 요약 중일 때 글을 보내고 {@code cancelled} 를 취소한 뒤, 그 차례와 이어진 차례가 끝날 때까지 기다린다. */
    private void cancelQueuedWhilePreparing(String early, List<String> cancelled) throws InterruptedException {
        CountDownLatch preparing = new CountDownLatch(1);
        openWorks.beforeList(() -> {
            preparing.countDown();
            await(release);
        });
        pendingRows.change(conversation.id(), queue -> queue.append("서울 여행", Instant.now()).append("숙소도", Instant.now()));
        List<Long> ids = pendingRows.read(conversation.id()).items().stream()
            .filter(item -> cancelled.contains(item.content())).map(PendingMessage::id).toList();
        TurnHandle handle = turns.open(dad.id(), conversation.id());
        running = Thread.ofVirtual().start(() -> {
            try {
                chat.runPendingMessages(dad, conversation.id(), handle, event -> {
                });
            } finally {
                turns.close(handle);
            }
        });
        await(preparing);
        pending.enqueue(dad, conversation.id(), early, true);
        pendingRows.change(conversation.id(), queue -> queue.without(ids));
        finish();
        awaitJudged();
        awaitUntil("대기 글 처리", () -> pendingRows.read(conversation.id()).isEmpty() && !turns.markOf(conversation.id()).running());
    }


    @Test
    @DisplayName("제출 전 맡긴 일 중지에 실패하면 글은 다음 차례로 두고 실패 이유도 기록한다")
    void recordsEarlyWorkStopFailure() throws InterruptedException {
        openWorks.use(List.of(new OpenWork("work:12", "운동화 찾기", "RUNNING", List.of())), false);
        stub().willJudge("{\"intent\":\"stop\",\"ambiguous\":false,\"stop\":{\"target\":\"work\",\"card\":\"work:12\"},\"followUp\":false}");
        pauseBeforeSubmit();
        pending.enqueue(dad, conversation.id(), "그 검색은 그만해", true);
        awaitJudged();
        assertThat(onlyPending().judgment()).isEqualTo(PendingJudgment.LATER);
        assertThat(judgedEvent().detail()).contains("\"applied\":\"LATER\"", "\"failure\":\"STOP_FAILED\"");
    }


    @Test
    @DisplayName("질문 직후 중지하면 제출하지 않고 중지 글만 한 번 남긴다")
    void stopsBeforeSubmit() throws InterruptedException {
        stub().willJudge(STOP);
        Long root = pauseBeforeSubmit();
        pending.enqueue(dad, conversation.id(), "그만해", true);
        awaitUntil("제출 전 중지 요청", () -> turns.isCancelled(root));
        finish();
        awaitJudged();

        assertThat(stub().received()).isEmpty();
        assertThat(stub().stopped()).isEmpty();
        assertThat(pendingRows.read(conversation.id()).isEmpty()).isTrue();
        List<ChatMessage> rows = messages.findByConversationIdOrderByIdAsc(conversation.id());
        assertThat(rows).extracting(ChatMessage::content).containsExactly("질문", "그만해");
        assertThat(rows.getLast().steerState()).isEqualTo(SteerState.STOPPED);
        assertThat(rows.getLast().steerExecutionId()).isEqualTo(root);
    }


    @Test
    @DisplayName("제출 응답 전에 중지와 새 요청을 함께 보내면 받은 실행만 중지하고 새 요청을 한 번 보낸다")
    void stopsDuringSubmitThenSendsOnce() throws InterruptedException {
        stub().willJudge(STOP_THEN);
        stub().willReturnInOrder(result("cancelled", ""), result("second", "노트북"));
        var grace = ReflectionTestUtils.getField(turns, "streamGrace");
        ReflectionTestUtils.setField(turns, "streamGrace", Duration.ofMillis(10));
        stub().holdSubmits();
        try {
            Long root = pauseBeforeSubmit();
            release.countDown();
            awaitUntil("첫 질문 제출", () -> !stub().received().isEmpty());
            pending.enqueue(dad, conversation.id(), "그만하고 대신 노트북 찾아 줘", true);
            awaitUntil("제출 중 중지 요청", () -> turns.isCancelled(root));
            TurnHandle handle = turns.find(root).orElseThrow();
            // 단추가 중지 응답을 기다리는 시간보다 오래 제출을 붙잡는다.
            assertThat(turns.awaitFirstStop(handle)).isFalse();
            assertThat(turns.awaitFirstStop(handle)).isFalse();
            assertThat(turns.isCancelled(root)).isTrue();
        } finally {
            ReflectionTestUtils.setField(turns, "streamGrace", grace);
            stub().releaseSubmits();
        }
        finish();
        awaitJudged();
        awaitUntil("후속 요청 완료", () -> stub().received().size() >= 2 && !turns.markOf(conversation.id()).running());
        assertThat(stub().stopped()).containsExactly("cancelled");
        assertThat(stub().received()).hasSize(2);
        assertThat(stub().received().getLast().input()).endsWith("그만하고 대신 노트북 찾아 줘");
        assertThat(lastQuestion().sentParts().parts()).extracting(SentParts.Part::line).containsExactly(SteerState.STOPPED);
        assertThat(pendingRows.read(conversation.id()).isEmpty()).isTrue();
    }


    @Test
    @DisplayName("제출 전에 보탠 말은 판단 중에 제출을 마쳐도 답을 멈추거나 끼워 넣지 않고 다음 차례로 보낸다")
    void keepsEarlyAdditionForNextTurn() throws InterruptedException {
        CountDownLatch judge = new CountDownLatch(1);
        CountDownLatch answer = new CountDownLatch(1);
        stub().willJudge(StubHermesRunsClient.STEER_VERDICT);
        stub().beforeJudgeAwait(() -> await(judge));
        stub().beforeAwait(() -> await(answer));
        try {
            pauseBeforeSubmit();
            pending.enqueue(dad, conversation.id(), "2만원 이하로", true);
            release.countDown();
            awaitUntil("루트 실행 등록", () -> turns.findByConversation(conversation.id()).orElseThrow().getRootRun() != null);
            judge.countDown();
            awaitJudged();
            assertThat(judgedApplied()).isEqualTo("LATER");
            assertThat(onlyPending().judgment()).isEqualTo(PendingJudgment.LATER);
            assertThat(stub().steered()).isEmpty();
            assertThat(stub().stopped()).isEmpty();
        } finally {
            judge.countDown();
            answer.countDown();
        }
        finish();
        awaitUntil("다음 차례", () -> stub().received().size() >= 2);
        assertThat(stub().received().getLast().input()).endsWith("2만원 이하로");
    }


    @Test
    @DisplayName("제출 직후 받은 글의 판단이 실패하면 그 사이 실행을 등록한 답에 한 번만 넣는다")
    void steersEarlyFailureWhenRunIsReady() throws InterruptedException {
        CountDownLatch judge = new CountDownLatch(1);
        CountDownLatch answer = new CountDownLatch(1);
        stub().willJudge("invalid");
        stub().beforeJudgeAwait(() -> await(judge));
        stub().beforeAwait(() -> await(answer));
        try {
            pauseBeforeSubmit();
            pending.enqueue(dad, conversation.id(), "그만해", true);
            release.countDown();
            awaitUntil("루트 실행 등록", () -> turns.findByConversation(conversation.id()).orElseThrow().getRootRun() != null);
            judge.countDown();
            awaitJudged();
            assertThat(judgedApplied()).isEqualTo("STEER");
            assertThat(stub().steered()).extracting(StubHermesRunsClient.SteerRequest::text).containsExactly("그만해");
            assertThat(pendingRows.read(conversation.id()).isEmpty()).isTrue();
        } finally {
            judge.countDown();
            answer.countDown();
        }
    }


    @Test
    @DisplayName("실행 번호를 저장하지 못해 오래 남은 판단 표시는 다음 차례로 돌린다")
    void sweepsUnboundJudgment() {
        pendingRows.change(conversation.id(), queue -> {
            var added = queue.append("요청", Instant.EPOCH);
            return added.withJudgment(added.items().getLast().id(), PendingJudgment.JUDGING, null, null, true);
        });
        judges.sweepStale(conversation.id());
        assertThat(onlyPending().judgment()).isEqualTo(PendingJudgment.LATER);
    }


    @Test
    @DisplayName("제출 전에 판단이 실패하고 아직 실행이 없으면 글을 다음 차례로 둔다")
    void keepsEarlyFailureWithoutRun() throws InterruptedException {
        stub().willJudge("invalid");
        pauseBeforeSubmit();
        pending.enqueue(dad, conversation.id(), "그만해", true);
        awaitJudged();
        assertThat(onlyPending().judgment()).isEqualTo(PendingJudgment.LATER);
        assertThat(stub().steered()).isEmpty();
    }


    private Long pauseBeforeSubmit() throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        running = Thread.ofVirtual().start(() -> chat.stream(dad, conversation.id(), "질문", null, event -> {
            if ("started".equals(event.type())) {
                started.countDown();
                await(release);
            }
        }));
        assertThat(started.await(WAIT_LIMIT.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
        return turns.findByConversation(conversation.id()).orElseThrow().getExecutionId();
    }


    @Test
    @DisplayName("순수한 중지로 판단하면 지금 답을 멈추고 그 글은 비서에게 보내지 않고 멈췄어요 행으로 남는다")
    void pureStopStopsWithoutSending() throws InterruptedException {
        stub().willJudge(STOP);
        stub().willReturn(result("cancelled", null));
        startRunningTurn();
        Long root = turns.findByConversation(conversation.id()).orElseThrow().getExecutionId();

        pending.enqueue(dad, conversation.id(), "그만해", true);
        awaitUntil("중지", () -> !stub().stopped().isEmpty());
        finish();
        awaitJudged();

        ChatMessage stopped = messages.findByConversationIdOrderByIdAsc(conversation.id()).getLast();
        assertThat(stopped.content()).isEqualTo("그만해");
        assertThat(stopped.steerState()).isEqualTo(SteerState.STOPPED);
        assertThat(stopped.steerExecutionId()).isEqualTo(root);
        assertThat(pendingRows.read(conversation.id()).isEmpty()).isTrue();
        assertThat(stub().received()).as("새 차례를 열지 않는다").hasSize(1);
        assertThat(stub().steered()).isEmpty();
    }


    @Test
    @DisplayName("그만해 글로 멈추면 먼저 기다리던 다른 글은 보내지 않고 멈춰 둔다")
    void pureStopTextHoldsOtherMessages() throws InterruptedException {
        stub().willJudge(STOP);
        stub().willReturn(result("cancelled", null));
        startRunningTurn();

        pending.enqueue(dad, conversation.id(), "카드 답", false);
        pending.enqueue(dad, conversation.id(), "그만해", true);
        awaitUntil("중지", () -> !stub().stopped().isEmpty());
        finish();
        awaitJudged();
        awaitUntil("turn 종료", () -> !turns.markOf(conversation.id()).running());

        assertThat(pendingRows.read(conversation.id()).held()).isTrue();
        assertThat(onlyPending().content()).isEqualTo("카드 답");
        assertThat(stub().received()).hasSize(1);
    }


    @Test
    @DisplayName("그만해 글로 지금 답은 멈췄지만 맡긴 하위 실행은 멈추지 못해도 먼저 기다리던 다른 글은 보내지 않고 멈춰 둔다")
    void partlyFailedStopTextHoldsOtherMessages() throws InterruptedException {
        stub().willJudge(STOP);
        stub().willReturn(result("cancelled", null));
        stub().willSteer(SteerOutcome.REJECTED);
        stub().onStop(runId -> {
            if ("run-child".equals(runId)) {
                throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "stop refused");
            }
        });
        startRunningTurn();
        saveRunningChild();

        pending.enqueue(dad, conversation.id(), "카드 답", false);
        pending.enqueue(dad, conversation.id(), "그만해", true);
        awaitJudged();
        assertThat(stub().stopped()).as("중지를 보낸 실행").containsExactly("cancelled", "run-child");
        finish();

        assertOtherMessageHeld();
    }


    @Test
    @DisplayName("그만해 글의 중지 응답을 잃어 실패로 끝나도 답이 실제로 멈췄으면 먼저 기다리던 다른 글은 보내지 않고 멈춰 둔다")
    void lostStopTextResponseHoldsOtherMessages() throws InterruptedException {
        stub().willJudge(STOP);
        stub().willReturn(result("cancelled", null));
        stub().willSteer(SteerOutcome.REJECTED);
        stub().onStop(runId -> {
            throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "stop response lost");
        });
        startRunningTurn();

        pending.enqueue(dad, conversation.id(), "카드 답", false);
        pending.enqueue(dad, conversation.id(), "그만해", true);
        awaitJudged();
        finish();

        assertOtherMessageHeld();
    }


    @Test
    @DisplayName("그만해 글로 지금 답이 먼저 끝나 목록에서 빠진 뒤 하위 실행 중지가 실패해도 먼저 기다리던 다른 글은 보내지 않고 멈춰 둔다")
    void childStopFailureAfterRootEndedHoldsOtherMessages() throws InterruptedException {
        stub().willJudge(STOP);
        stub().willReturn(result("cancelled", null));
        stub().willSteer(SteerOutcome.REJECTED);
        startRunningTurn();
        AgentExecution root = saveRunningChild();
        stub().onStop(runId -> {
            if ("run-child".equals(runId)) {
                turns.untrackRun(root.id(), "cancelled");
                throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "stop refused");
            }
        });

        pending.enqueue(dad, conversation.id(), "카드 답", false);
        pending.enqueue(dad, conversation.id(), "그만해", true);
        awaitJudged();
        assertThat(stub().stopped()).as("중지를 보낸 실행").containsExactly("cancelled", "run-child");
        finish();

        assertOtherMessageHeld();
    }


    @Test
    @DisplayName("그만해 글의 중지가 실패한 뒤 같은 답을 단추로 멈추면 그만해는 멈췄어요로 남고 기다리던 다른 글만 한 번 보낸다")
    void buttonAfterFailedStopTextSendsOtherMessages() throws InterruptedException {
        AtomicInteger stops = new AtomicInteger();
        stub().willJudge(STOP);
        stub().willReturn(result("cancelled", null));
        stub().willSteer(SteerOutcome.REJECTED);
        stub().onStop(runId -> {
            if (stops.getAndIncrement() == 0) {
                throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "stop refused");
            }
        });
        startRunningTurn();
        Long root = turns.findByConversation(conversation.id()).orElseThrow().getExecutionId();
        pending.enqueue(dad, conversation.id(), "카드 답", false);
        pending.enqueue(dad, conversation.id(), "그만해", true);
        awaitJudged();

        chat.stop(dad, root);
        stub().willReturn(result("completed", "답"));
        finish();
        awaitUntil("카드 답의 차례", () -> stub().received().size() == 2);
        awaitUntil("turn 종료", () -> !turns.markOf(conversation.id()).running());

        assertThat(stub().received().get(1).input()).contains("카드 답").doesNotContain("그만해");
        assertStopTextRow(SteerState.STOPPED);
        assertThat(pendingRows.read(conversation.id()).items()).isEmpty();
        assertThat(pendingRows.read(conversation.id()).held()).isFalse();
    }


    @Test
    @DisplayName("멈추지 못한 그만해 글을 지금 반영으로 다시 넣었다가 거절돼도 단추로 멈추면 멈췄어요로 남고 보내지 않는다")
    void steeredAgainStopTextIsStillNotSentAfterButton() throws InterruptedException {
        stopTextFailsOnceThenRejected();
        stub().willSteer(SteerOutcome.REJECTED);
        pending.steerNow(dad, conversation.id(), onlyPending().id());

        chat.stop(dad, turns.findByConversation(conversation.id()).orElseThrow().getExecutionId());
        finish();
        awaitUntil("turn 종료", () -> !turns.markOf(conversation.id()).running());

        assertStopTextRow(SteerState.STOPPED);
        assertThat(pendingRows.read(conversation.id()).items()).isEmpty();
        assertThat(stub().received()).as("새 차례를 열지 않는다").hasSize(1);
    }


    @Test
    @DisplayName("멈추지 못한 그만해 글의 거절 응답이 멈춘 답이 닫힌 뒤에 와도 멈췄어요로 남고 보내지 않는다")
    void rejectionAfterStoppedTurnClosedIsNotSent() throws InterruptedException {
        stopTextFailsOnceThenRejected();
        Long root = turns.findByConversation(conversation.id()).orElseThrow().getExecutionId();
        Long id = onlyPending().id();
        pendingRows.change(conversation.id(), queue -> queue.steeringAgain(id, root));
        chat.stop(dad, root);
        finish();
        awaitUntil("turn 종료", () -> !turns.markOf(conversation.id()).running());

        ledger.reject(conversation, id);

        assertStopTextRow(SteerState.STOPPED);
        assertThat(pendingRows.read(conversation.id()).items()).isEmpty();
        assertThat(stub().received()).as("새 차례를 열지 않는다").hasSize(1);
    }


    @Test
    @DisplayName("멈추지 못한 그만해 글을 두고 답이 정상으로 끝나면 전처럼 다음 차례로 한 번 간다")
    void failedStopTextGoesNextWhenAnswerCompletes() throws InterruptedException {
        stub().willJudge(STOP);
        stub().willReturn(result("completed", "답"));
        stub().willSteer(SteerOutcome.REJECTED);
        stub().onStop(runId -> {
            throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "stop refused");
        });
        startRunningTurn();
        pending.enqueue(dad, conversation.id(), "그만해", true);
        awaitJudged();
        finish();
        awaitUntil("그만해의 차례", () -> stub().received().size() == 2);
        awaitUntil("turn 종료", () -> !turns.markOf(conversation.id()).running());

        assertThat(stub().received().get(1).input()).contains("그만해");
        assertThat(pendingRows.read(conversation.id()).items()).isEmpty();
    }


    @Test
    @DisplayName("중지 단추가 실패한 뒤 그만해 글로만 멈추면 먼저 기다리던 다른 글은 멈춰 둔다")
    void stopTextAfterFailedButtonHoldsOtherMessages() throws InterruptedException {
        AtomicInteger stops = new AtomicInteger();
        stub().willJudge(STOP);
        stub().willReturn(result("cancelled", null));
        stub().onStop(runId -> {
            if (stops.getAndIncrement() == 0) {
                throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "stop refused");
            }
        });
        startRunningTurn();
        Long root = turns.findByConversation(conversation.id()).orElseThrow().getExecutionId();
        assertThatThrownBy(() -> chat.stop(dad, root)).isInstanceOf(ApiException.class);

        pending.enqueue(dad, conversation.id(), "카드 답", false);
        pending.enqueue(dad, conversation.id(), "그만해", true);
        awaitJudged();
        finish();
        awaitUntil("turn 종료", () -> !turns.markOf(conversation.id()).running());

        assertThat(pendingRows.read(conversation.id()).held()).isTrue();
        assertThat(onlyPending().content()).isEqualTo("카드 답");
        assertThat(stub().received()).hasSize(1);
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("그만해 글과 중지 단추가 겹치면 어느 쪽이 먼저든 그만해는 멈췄어요로 남고 기다리던 다른 글은 한 번만 보낸다")
    void buttonWithPureStopTextSendsOtherMessages(boolean buttonFirst) throws InterruptedException {
        CountDownLatch judging = new CountDownLatch(1);
        stub().willJudge(STOP);
        stub().willReturn(result("cancelled", null));
        stub().beforeJudgeAwait(() -> await(judging));
        startRunningTurn();
        Long root = turns.findByConversation(conversation.id()).orElseThrow().getExecutionId();
        pending.enqueue(dad, conversation.id(), "카드 답", false);
        pending.enqueue(dad, conversation.id(), "그만해", true);
        awaitUntil("판단 실행 제출", () -> !stub().judged().isEmpty());

        if (buttonFirst) {
            chat.stop(dad, root);
            judging.countDown();
            awaitJudged();
        } else {
            judging.countDown();
            awaitJudged();
            chat.stop(dad, root);
        }
        stub().willReturn(result("completed", "답"));
        finish();
        awaitUntil("카드 답의 차례", () -> stub().received().size() == 2);

        assertSentAfterStop("카드 답");
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id()))
            .filteredOn(message -> "그만해".equals(message.content()))
            .extracting(ChatMessage::steerState)
            .containsExactly(SteerState.STOPPED);
    }


    @Test
    @DisplayName("멈춘 뒤 할 요청이 있는 중지는 멈춘 줄에서 그 글만 먼저 보내고 다른 대기 글은 멈춘 채 남긴다")
    void stopThenSendSendsOnlyThatText() throws InterruptedException {
        stub().willJudge(STOP_THEN);
        stub().willReturn(result("cancelled", null));
        startRunningTurn();

        pending.enqueue(dad, conversation.id(), "카드 답", false);
        pending.enqueue(dad, conversation.id(), "그만하고 노트북 찾아 줘", true);
        awaitUntil("중지", () -> !stub().stopped().isEmpty());
        stub().willReturn(result("completed", "노트북"));
        finish();
        awaitUntil("먼저 보낸 글의 차례", () -> stub().received().size() == 2);
        awaitUntil("turn 종료", () -> !turns.markOf(conversation.id()).running());

        assertThat(stub().received().get(1).input()).endsWith("그만하고 노트북 찾아 줘").doesNotContain("카드 답");
        assertThat(pendingRows.read(conversation.id()).items()).extracting(PendingMessage::content).containsExactly("카드 답");
        assertThat(pendingRows.read(conversation.id()).held()).isTrue();
        assertThat(lastQuestion().sentParts().parts()).extracting(SentParts.Part::line).containsExactly(SteerState.STOPPED);
    }


    @Test
    @DisplayName("판단하는 사이 답이 먼저 끝나면 기다렸다가 그 글을 다음 차례로 넘기고 조각에 이어서 할게요 한 줄을 단다")
    void answerEndingDuringJudgmentCarriesOver() throws InterruptedException {
        CountDownLatch judging = new CountDownLatch(1);
        CountDownLatch answerEnded = new CountDownLatch(1);
        stub().beforeJudgeAwait(() -> {
            judging.countDown();
            await(answerEnded);
        });
        startRunningTurn();

        pending.enqueue(dad, conversation.id(), "색은 검정으로", true);
        assertThat(judging.await(WAIT_LIMIT.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
        finish();
        assertThat(stub().received()).as("판단 중에는 대기 글의 차례를 붙잡는다").hasSize(1);
        answerEnded.countDown();
        awaitUntil("넘긴 글의 차례", () -> stub().received().size() == 2);
        awaitUntil("turn 종료", () -> !turns.markOf(conversation.id()).running());

        assertThat(stub().steered()).isEmpty();
        assertThat(lastQuestion().sentParts().parts()).extracting(SentParts.Part::line).containsExactly(SteerState.CARRIED_OVER);
        assertThat(judgedApplied()).isEqualTo("CARRY");
    }


    @Test
    @DisplayName("순수한 중지인데 판단하는 사이 답이 끝나면 보내지 않고 이미 답이 끝났어요 행만 남긴다")
    void pureStopAfterAnswerEndedIsAlreadyDone() throws InterruptedException {
        CountDownLatch answerEnded = new CountDownLatch(1);
        CountDownLatch judging = new CountDownLatch(1);
        stub().willJudge(STOP);
        stub().beforeJudgeAwait(() -> {
            judging.countDown();
            await(answerEnded);
        });
        startRunningTurn();

        pending.enqueue(dad, conversation.id(), "그만", true);
        assertThat(judging.await(WAIT_LIMIT.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
        finish();
        answerEnded.countDown();
        awaitJudged();

        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id()).getLast().steerState()).isEqualTo(SteerState.ALREADY_DONE);
        assertThat(stub().received()).hasSize(1);
        assertThat(stub().stopped()).as("나중에 열린 turn 이나 끝난 turn 을 멈추지 않는다").isEmpty();
    }


    @Test
    @DisplayName("방향 바꾸기를 Hermes 가 거절하면 나중에로 두어 지금 반영으로 다시 넣을 수 있게 한다")
    void rejectedSteerBecomesLater() throws InterruptedException {
        stub().willSteer(SteerOutcome.REJECTED);
        startRunningTurn();

        pending.enqueue(dad, conversation.id(), "창가로", true);
        awaitJudged();

        assertThat(onlyPending().judgment()).isEqualTo(PendingJudgment.LATER);
        assertThat(onlyPending().steering()).isFalse();
    }


    @Test
    @DisplayName("판단 실행이 실패하면 멈추지 않고 그 글을 도는 답에 한 번만 넣고 다시 판단하지 않는다")
    void judgeFailureSteersOnce() throws InterruptedException {
        stub().willJudge(command -> null);
        startRunningTurn();

        pending.enqueue(dad, conversation.id(), "2만원 이하로", true);
        awaitJudged();

        assertThat(stub().steered()).extracting(StubHermesRunsClient.SteerRequest::text).containsExactly("2만원 이하로");
        assertThat(stub().judged()).hasSize(1);
        assertThat(stub().stopped()).isEmpty();
        assertThat(judgedEvent().detail()).contains("\"applied\":\"STEER\"", "\"failure\":\"HERMES_ERROR\"");
    }


    @Test
    @DisplayName("판단하는 사이 정리가 그 글을 바꾸면 늦게 온 판단 결과를 버린다")
    void lateResultIsDiscardedAfterCleanup() throws InterruptedException {
        stub().beforeJudgeAwait(() -> ledger.releaseStaleJudgments(conversation.id()));
        startRunningTurn();

        pending.enqueue(dad, conversation.id(), "색은 검정으로", true);
        awaitJudged();

        assertThat(stub().steered()).as("정리한 글을 다시 넣지 않는다").isEmpty();
        assertThat(onlyPending().judgment()).isEqualTo(PendingJudgment.LATER);
        assertThat(judgedEvent().detail()).contains("\"applied\":null");
    }


    @Test
    @DisplayName("판단 중인 글은 보내기 취소를 막는다")
    void cancelIsRefusedWhileJudging() throws InterruptedException {
        CountDownLatch judging = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(1);
        stub().beforeJudgeAwait(() -> {
            judging.countDown();
            await(done);
        });
        startRunningTurn();
        pending.enqueue(dad, conversation.id(), "색은 검정으로", true);
        assertThat(judging.await(WAIT_LIMIT.toMillis(), TimeUnit.MILLISECONDS)).isTrue();

        Long pendingId = onlyPending().id();
        assertThatThrownBy(() -> pending.cancel(dad, conversation.id(), pendingId))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_BUSY));
        done.countDown();
    }


    @Test
    @DisplayName("맡긴 일을 멈추라는 판단이면 그 일만 그만두고 지금 답은 계속하며 그 글은 멈췄어요 행으로 남고, 답을 멈춘 글이 아니라고 적힌다")
    void workStopStopsOnlyThatWork() throws InterruptedException {
        openWorks.use(List.of(new OpenWork("work:12", "운동화 찾기", "RUNNING", List.of())), true);
        stub().willJudge("{\"intent\":\"stop\",\"ambiguous\":false,\"stop\":{\"target\":\"work\",\"card\":\"work:12\"},\"followUp\":false}");
        startRunningTurn();

        pending.enqueue(dad, conversation.id(), "그 검색은 그만해", true);
        awaitJudged();

        assertThat(openWorks.stopped()).containsExactly("work:12");
        assertThat(stub().stopped()).as("지금 답은 멈추지 않는다").isEmpty();
        ChatMessage stop = messages.findByConversationIdOrderByIdAsc(conversation.id()).getLast();
        assertThat(stop.steerState()).isEqualTo(SteerState.STOPPED);
        assertThat(executionQuestions.workStopsDuring(List.of(stop.steerExecutionId()))).containsExactly(stop.id());
        assertThat(pendingRows.read(conversation.id()).isEmpty()).isTrue();
        assertThat(stub().judged().getFirst().input()).contains("work:12", "운동화 찾기");
    }


    @Test
    @DisplayName("맡긴 일을 멈추고 이어서 할 요청이 있으면 그 일을 그만두고 같은 글을 도는 답에 넣는다")
    void workStopWithFollowUpSteers() throws InterruptedException {
        openWorks.use(List.of(new OpenWork("task:7", "검색", "RUNNING", List.of())), true);
        stub().willJudge("{\"intent\":\"stop\",\"ambiguous\":false,\"stop\":{\"target\":\"work\",\"card\":\"task:7\"},\"followUp\":true}");
        startRunningTurn();

        pending.enqueue(dad, conversation.id(), "그 검색은 그만하고 대신 노트북 찾아 줘", true);
        awaitJudged();

        assertThat(openWorks.stopped()).containsExactly("task:7");
        assertThat(stub().steered()).extracting(StubHermesRunsClient.SteerRequest::text).containsExactly("그 검색은 그만하고 대신 노트북 찾아 줘");
        assertThat(judgedApplied()).isEqualTo("STOP_WORK");
    }


    @Test
    @DisplayName("맡긴 일을 그만두지 못하면 멈추지 않고 그 글을 도는 답에 넣는다")
    void workStopFailureSteers() throws InterruptedException {
        openWorks.use(List.of(new OpenWork("work:12", "운동화 찾기", "RUNNING", List.of())), false);
        stub().willJudge("{\"intent\":\"stop\",\"ambiguous\":false,\"stop\":{\"target\":\"work\",\"card\":\"work:12\"},\"followUp\":false}");
        startRunningTurn();

        pending.enqueue(dad, conversation.id(), "그 검색은 그만해", true);
        awaitJudged();

        assertThat(stub().steered()).extracting(StubHermesRunsClient.SteerRequest::text).containsExactly("그 검색은 그만해");
        assertThat(judgedEvent().detail()).contains("\"applied\":\"STEER\"", "\"failure\":\"STOP_FAILED\"");
    }


    @Test
    @DisplayName("나중에로 둔 글을 지금 반영하면 그 글만 도는 답에 넣고 앞의 다른 나중 글은 그대로 둔다")
    void steerNowSteersOnlyThatText() throws InterruptedException {
        stub().willJudge(NEW);
        startRunningTurn();
        pending.enqueue(dad, conversation.id(), "앞 새 요청", true);
        pending.enqueue(dad, conversation.id(), "뒤 새 요청", true);
        awaitJudged();
        Long later = pendingRows.read(conversation.id()).items().get(1).id();

        pending.steerNow(dad, conversation.id(), later);

        assertThat(stub().steered()).extracting(StubHermesRunsClient.SteerRequest::text).containsExactly("뒤 새 요청");
        assertThat(pendingRows.read(conversation.id()).items()).extracting(PendingMessage::content).containsExactly("앞 새 요청");
    }


    @Test
    @DisplayName("지금 반영을 누른 사이 답이 끝나 steer 가 거절되면 그 글은 대기 줄에 갇히지 않고 다음 차례로 간다")
    void steerNowAfterTurnEndOpensNextTurn() throws InterruptedException {
        stub().willJudge(NEW);
        startRunningTurn();
        pending.enqueue(dad, conversation.id(), "새 요청", true);
        awaitJudged();
        Long later = onlyPending().id();
        AtomicBoolean ended = new AtomicBoolean();
        // 끼우는 중 표시를 붙인 직후의 pending 사건에서 도는 답을 끝낸다. 닫힐 때의 다음 차례 열기는 그 표시에 막힌다
        Runnable unsubscribe = hub.subscribe(conversation.id(), event -> {
            boolean steering = pendingRows.read(conversation.id()).find(later).map(PendingMessage::steering).orElse(false);
            if (steering && ended.compareAndSet(false, true)) {
                try {
                    finish();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        try {
            pending.steerNow(dad, conversation.id(), later);
        } finally {
            unsubscribe.run();
        }

        assertThat(ended).as("끼우는 중 표시가 붙은 사이 답을 끝냈다").isTrue();
        assertThat(stub().steered()).as("끝난 답에는 넣지 않는다").isEmpty();
        awaitUntil("다음 차례로 보냄", () -> pendingRows.read(conversation.id()).items().isEmpty()
            && !turns.markOf(conversation.id()).running());
        assertThat(stub().received()).hasSize(2);
        assertThat(lastQuestion().content()).isEqualTo("새 요청");
    }


    @Test
    @DisplayName("다음 차례가 대기 묶음을 읽은 뒤 저장하기 전에 그 글에 판단 중 표시가 붙으면 보내지 않고 판단 결과를 기다린다")
    void judgingMarkedAfterReadIsNotSent() throws InterruptedException {
        PendingQueueFixtures.queue(pendingRows, conversation.id(), "그만해", false, Instant.parse("2026-12-08T00:00:00Z"));
        Long id = onlyPending().id();
        AtomicBoolean marked = new AtomicBoolean();
        // 대기 묶음을 읽은 뒤 질문을 저장하기 바로 앞에서 그 글에 판단 중 표시를 붙인다. 판단 시작과 다음 차례 열기가 겹친 순서다
        openWorks.beforeList(() -> {
            if (marked.compareAndSet(false, true)) {
                pendingRows.change(conversation.id(),
                    queue -> queue.withJudgment(id, PendingJudgment.JUDGING, 1L, Instant.parse("2026-12-08T00:00:01Z")));
            }
        });
        TurnHandle handle = turns.open(dad.id(), conversation.id());
        try {
            chat.runPendingMessages(dad, conversation.id(), handle, event -> {
            });

            assertThat(marked).isTrue();
            assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id())).as("질문을 남기지 않는다").isEmpty();
            assertThat(stub().received()).as("Hermes 에 보내지 않는다").isEmpty();
            assertThat(onlyPending().judgment()).isEqualTo(PendingJudgment.JUDGING);
        } finally {
            // 판단 스레드가 없는 표시라 닫기 전에 지운다. 남기면 닫을 때의 정리가 그 글을 다음 차례로 보낸다
            pendingRows.change(conversation.id(), queue -> queue.without(List.of(id)));
            turns.close(handle);
        }
    }


    @Test
    @DisplayName("기능이 꺼진 사용자의 답 중 글은 판단하지 않고 지금 대기열로 간다")
    void disabledUserKeepsCurrentQueue() throws InterruptedException {
        midTurnUsers.clear();
        startRunningTurn();

        pending.enqueue(dad, conversation.id(), "색은 검정으로", true);

        assertThat(onlyPending().judgment()).isNull();
        assertThat(stub().judged()).isEmpty();
        assertThat(stub().steered()).isEmpty();
    }


    private PendingMessage onlyPending() {
        List<PendingMessage> items = pendingRows.read(conversation.id()).items();
        assertThat(items).hasSize(1);
        return items.getFirst();
    }


    private ChatMessage lastQuestion() {
        return messages.findByConversationIdOrderByIdAsc(conversation.id()).stream()
            .filter(message -> message.role() == MessageRole.USER && message.sentParts() != null)
            .reduce((first, second) -> second)
            .orElseThrow();
    }


    private ExecutionEvent judgedEvent() {
        return executionEvents.findAll().stream().filter(event -> event.eventType() == ExecutionEventType.INTENT_JUDGED).findFirst().orElseThrow();
    }


    private String judgedApplied() {
        String detail = judgedEvent().detail();
        int at = detail.indexOf("\"applied\":\"");
        return at < 0 ? null : detail.substring(at + 11, detail.indexOf('"', at + 11));
    }


    private void startRunningTurn() throws InterruptedException {
        CountDownLatch awaitingResult = new CountDownLatch(1);
        CountDownLatch gate = release;
        stub().beforeAwait(() -> {
            awaitingResult.countDown();
            await(gate);
        });
        running = Thread.ofVirtual().start(() -> {
            try {
                chat.stream(dad, conversation.id(), "질문", null, event -> {
                });
            } catch (ApiException ignored) {
                // 단언은 이력과 대기 줄로 한다.
            }
        });
        assertThat(awaitingResult.await(WAIT_LIMIT.toMillis(), TimeUnit.MILLISECONDS)).as("결과 조회 진입").isTrue();
    }


    /** 도는 turn 을 끝낸다. 다음 차례는 붙잡지 않는다. */
    private void finish() throws InterruptedException {
        stub().beforeAwait(() -> {
        });
        release.countDown();
        assertThat(running.join(WAIT_LIMIT)).as("검사가 띄운 turn 종료").isTrue();
        running = null;
    }


    /** 그만해 글의 첫 중지가 실패하고 끼우기도 거절돼 대기 줄에 남은 상태를 만든다. 다음 중지는 받아들인다. */
    private void stopTextFailsOnceThenRejected() throws InterruptedException {
        AtomicInteger stops = new AtomicInteger();
        stub().willJudge(STOP);
        stub().willReturn(result("cancelled", null));
        stub().willSteer(SteerOutcome.REJECTED);
        stub().onStop(runId -> {
            if (stops.getAndIncrement() == 0) {
                throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "stop refused");
            }
        });
        startRunningTurn();
        pending.enqueue(dad, conversation.id(), "그만해", true);
        awaitJudged();
        assertThat(onlyPending().judgment()).isEqualTo(PendingJudgment.LATER);
    }


    private void assertStopTextRow(SteerState state) {
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id()))
            .filteredOn(message -> "그만해".equals(message.content()))
            .extracting(ChatMessage::steerState)
            .containsExactly(state);
    }


    /** 지금 도는 답이 맡긴 하위 실행 {@code run-child} 를 도는 중으로 저장하고 지금 답의 실행을 돌려준다. */
    private AgentExecution saveRunningChild() {
        AgentExecution root = executions.findById(turns.findByConversation(conversation.id()).orElseThrow().getExecutionId()).orElseThrow();
        executions.save(AgentExecution.builder().userId(dad.id()).agentId(root.agentId()).parentExecutionId(root.id()).rootExecutionId(root.id())
            .profileName("dad").hermesRunId("run-child").costMode(CostMode.SUBSCRIPTION).status(ExecutionStatus.RUNNING).startedAt(Instant.now())
            .build());
        return root;
    }


    private void assertOtherMessageHeld() {
        awaitUntil("turn 종료", () -> !turns.markOf(conversation.id()).running());
        assertThat(pendingRows.read(conversation.id()).held()).isTrue();
        assertThat(pendingRows.read(conversation.id()).items()).extracting(PendingMessage::content).contains("카드 답");
        assertThat(stub().received()).as("새 차례를 열지 않는다").hasSize(1);
    }


    private void awaitJudged() {
        awaitUntil("답 중 글 판단", () -> !judges.judging(conversation.id())
            && pendingRows.read(conversation.id()).items().stream().noneMatch(item -> item.judgment() == PendingJudgment.JUDGING));
    }


    private static void await(CountDownLatch latch) {
        try {
            latch.await(WAIT_LIMIT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }


    private static HermesRunResult result(String runId, String output) {
        String status = "cancelled".equals(runId) ? "cancelled" : "completed";
        return HermesRunResult.of(runId, "session", status, output, "model", "provider", TokenUsage.empty());
    }


    private static void awaitUntil(String what, BooleanSupplier condition) {
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                fail("기다린 일이 끝나지 않았다: " + what);
            }
            Thread.onSpinWait();
        }
    }
}
