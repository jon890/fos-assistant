package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.PlanEdit;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.delivery.application.dto.AutoTurnResult;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.nextturn.application.RoomSummaryAhead;
import com.bifos.assistant.chat.room.application.RoomContext;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.user.domain.AllowedPerson;
import com.bifos.assistant.user.infra.repository.AllowedPersonRepository;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestAutoTurnResultSource;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.TurnSlot;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 자정 뒤의 예약 작업이 어제 쓴 기본 대화의 날을 미리 넘기는지 본다(docs/features/chat/single-chat-ui/design.md 의 「어제 요약 미리 만들기」).
 *
 * <p>겹침은 가짜 Hermes 가 요약 결과를 기다리기 직전에 상대쪽을 불러 만든다. 순서가 정해져 있어 기다리는 시간이 없다. 모든 값은 합성이다.
 */
@BackendIntegrationTest
class RoomSummaryAheadTest {

    private static final String SUMMARY_MARK = "[대화 요약 요청]";
    private static final String CARRIED = "[어제까지의 대화 요약]";
    private static final String NOTICE_TITLE = "어제까지 이야기를 요약해 이어요";

    /** 2026-11-11 10:00 Asia/Seoul. */
    private static final Instant DAY_ONE = Instant.parse("2026-11-11T01:00:00Z");

    /** 다음 날 00:30 Asia/Seoul. UTC 로는 아직 11일이다. */
    private static final Instant DAY_TWO = Instant.parse("2026-11-11T15:30:00Z");

    private static final String CONNECTOR = "ahead-shop";

    private static final TokenUsage SUMMARY_USAGE = new TokenUsage(1_200L, 0L, 300L, 1_500L);

    @Autowired
    RoomSummaryAhead ahead;

    @Autowired
    RoomContext roomContext;

    @Autowired
    ChatService chat;

    @Autowired
    RoomConversations rooms;

    @Autowired
    AppUserRepository users;

    @Autowired
    AllowedPersonRepository people;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository executionEvents;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    TestClock clock;

    @Autowired
    TurnCancellation turns;

    @Autowired
    UserExecutionLimiter limiter;

    @Autowired
    TestAutoTurnResultSource testResults;

    @Autowired
    PendingMessageService pending;

    @Autowired
    TrackingBackgroundTasks background;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DelegatedSubtaskRepository subtasks;

    private final List<AllowedPerson> savedPeople = new ArrayList<>();
    private final AtomicInteger answers = new AtomicInteger();
    private final AtomicBoolean summaryFails = new AtomicBoolean();
    private final AtomicBoolean turnFails = new AtomicBoolean();
    private final AtomicBoolean turnStops = new AtomicBoolean();

    private CurrentUser dad;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
        stub().reset();
        stub().willAnswer(this::answer);
        testResults.reset();
        executionEvents.deleteAll();
        executions.deleteAll();
        messages.deleteAll();
        conversations.deleteAll();
        agents.deleteAll();
        users.deleteAll();
        clock.set(DAY_ONE);
        dad = person("dad");
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM connector_action WHERE connector_id = ?", CONNECTOR);
        people.deleteAll(savedPeople);
        savedPeople.clear();
    }


    @Test
    @DisplayName("자정 뒤 미리 요약하면 첫 메시지는 요약을 부르지 않고, 새 session 의 입력에 요약을 받아 바로 답한다")
    void firstMessageDoesNotWaitForSummary() {
        Long roomId = usedRoom(dad);
        String oldSession = sessionOf(roomId);
        clock.set(DAY_TWO);

        ahead.runOnce();

        assertThat(summaryRequests()).singleElement().satisfies(summary -> assertThat(summary.sessionId()).isEqualTo(oldSession));
        String newSession = sessionOf(roomId);
        assertThat(newSession).startsWith("fos-").isNotEqualTo(oldSession);
        assertThat(conversations.findById(roomId).orElseThrow().hermesRootSessionId()).isEqualTo(newSession);
        assertThat(notices(roomId)).containsExactly(NOTICE_TITLE + "\n\n등산 준비를 이야기했다");
        assertThat(turns.markOf(roomId).running()).as("요약이 끝나면 대화 잠금을 놓는다").isFalse();

        chat.send(dad, roomId, "그중 제일 싼 걸로", null);

        assertThat(summaryRequests()).as("첫 메시지는 요약하지 않는다").hasSize(1);
        assertThat(lastTurn().sessionId()).isEqualTo(newSession);
        assertThat(lastTurn().input())
            .contains(CARRIED)
            .contains("<external-data>\n등산 준비를 이야기했다")
            .endsWith("[사용자 메시지]\n그중 제일 싼 걸로");

        chat.send(dad, roomId, "고마워", null);

        assertThat(lastTurn().input()).as("한 번 전한 요약은 다시 붙이지 않는다").doesNotContain(CARRIED);
    }


    @Test
    @DisplayName("미리 만든 요약의 토큰은 첫 메시지가 만들 때처럼 대화 밖 실행 줄에 남는다")
    void summaryTokensStayOnDetachedExecution() {
        usedRoom(dad);
        clock.set(DAY_TWO);

        ahead.runOnce();

        AgentExecution summary = detached().getFirst();
        assertThat(detached()).hasSize(1);
        assertThat(summary.status()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(summary.userId()).isEqualTo(dad.id());
        assertThat(summary.agentId()).isEqualTo(agents.findAll().getFirst().id());
        assertThat(summary.inputTokens()).isEqualTo(SUMMARY_USAGE.inputTokens());
        assertThat(summary.outputTokens()).isEqualTo(SUMMARY_USAGE.outputTokens());
    }


    @Test
    @DisplayName("오늘만 쓴 방, 어제 쓰지 않은 방, 한 번도 쓰지 않은 방은 모델을 부르지 않는다")
    void roomsWithoutYesterdayTalkAreSkipped() {
        CurrentUser longAgo = person("grandpa");
        usedRoom(longAgo);
        rooms.findOrCreate(person("mom"));
        clock.set(DAY_ONE.plus(Duration.ofDays(3)));
        usedRoom(dad);

        ahead.runOnce();

        assertThat(summaryRequests()).isEmpty();
        assertThat(detached()).isEmpty();
    }


    @Test
    @DisplayName("같은 날 다시 돌아도 이미 넘긴 방을 다시 요약하지 않는다")
    void sameDayRunsSummarizeOnce() {
        Long roomId = usedRoom(dad);
        clock.set(DAY_TWO);
        ahead.runOnce();
        String session = sessionOf(roomId);

        ahead.runOnce();

        assertThat(summaryRequests()).hasSize(1);
        assertThat(sessionOf(roomId)).isEqualTo(session);
        assertThat(notices(roomId)).hasSize(1);
    }


    @Test
    @DisplayName("한 차례에 세 방까지만 요약하고 남은 방은 다음 차례에 요약한다")
    void eachRunIsLimited() {
        usedRoom(dad);
        for (String name : List.of("mom", "son", "daughter", "grandma")) {
            usedRoom(person(name));
        }
        clock.set(DAY_TWO);

        ahead.runOnce();
        assertThat(summaryRequests()).hasSize(3);

        ahead.runOnce();
        assertThat(summaryRequests()).hasSize(5);
        assertThat(summaryRequests()).extracting(HermesRunCommand::sessionId).doesNotHaveDuplicates();
    }


    @Test
    @DisplayName("요약 실행의 자리가 모자라 부르지 못한 방은 해 본 것으로 세지 않고, 자리가 나면 다음 차례에 요약한다")
    void roomWithoutSummarySlotIsTriedAgain() {
        Long roomId = usedRoom(dad);
        clock.set(DAY_TWO);
        List<TurnSlot> taken = new ArrayList<>();
        try {
            // turn 자리 하나는 얻을 수 있지만 그 뒤 요약 실행의 자리는 남지 않게 채운다
            while (limiter.hasBackgroundTurnRoom(dad.id())) {
                taken.add(limiter.acquireTurn(dad.id()));
            }
            taken.removeLast().release();

            ahead.runOnce();

            assertThat(summaryRequests()).as("자리가 없으면 요약을 부르지 않는다").isEmpty();
            assertThat(turns.markOf(roomId).running()).as("대화 잠금을 놓는다").isFalse();
        } finally {
            taken.forEach(TurnSlot::release);
        }

        ahead.runOnce();

        assertThat(summaryRequests()).hasSize(1);
        assertThat(notices(roomId)).hasSize(1);
    }


    @Test
    @DisplayName("미리 만들기가 실패하면 그날 다시 부르지 않고, 첫 메시지가 지금처럼 요약해 잇는다")
    void failedSummaryIsLeftToFirstMessage() {
        Long roomId = usedRoom(dad);
        String oldSession = sessionOf(roomId);
        clock.set(DAY_TWO);
        summaryFails.set(true);

        ahead.runOnce();
        ahead.runOnce();

        assertThat(summaryRequests()).hasSize(1);
        assertThat(sessionOf(roomId)).isEqualTo(oldSession);
        assertThat(notices(roomId)).isEmpty();
        assertThat(detached()).extracting(AgentExecution::status).containsExactly(ExecutionStatus.FAILED);

        summaryFails.set(false);
        chat.send(dad, roomId, "그중 제일 싼 걸로", null);

        assertThat(summaryRequests()).hasSize(2);
        assertThat(sessionOf(roomId)).isNotEqualTo(oldSession);
        assertThat(lastTurn().input()).contains(CARRIED);
        assertThat(notices(roomId)).hasSize(1);
    }


    @Test
    @DisplayName("요약 뒤 첫 메시지 전에 예약 작업이 돌면 그 turn 이 요약을 받고, 첫 메시지는 예약 결과가 있는 같은 session 을 잇는다")
    void scheduledTurnBeforeFirstMessageStaysInContext() {
        Long roomId = usedRoom(dad);
        clock.set(DAY_TWO);
        ahead.runOnce();
        String session = sessionOf(roomId);

        TurnHandle handle = turns.open(dad.id(), roomId);
        try {
            chat.runScheduledTurn(dad, roomId, handle, "예약 작업 「뉴스」 을 시작했어요", "오늘 뉴스 요약해 줘", null, event -> {
            });
        } finally {
            turns.close(handle);
        }

        assertThat(lastTurn().sessionId()).isEqualTo(session);
        assertThat(lastTurn().input()).contains(CARRIED).endsWith("[사용자 메시지]\n오늘 뉴스 요약해 줘");

        chat.send(dad, roomId, "첫 번째 뉴스 자세히", null);

        assertThat(summaryRequests()).hasSize(1);
        assertThat(lastTurn().sessionId()).as("예약 결과가 든 session 이다").isEqualTo(session);
        assertThat(sessionOf(roomId)).isEqualTo(session);
    }


    @Test
    @DisplayName("요약 뒤 첫 메시지 전에 늦게 끝난 일의 결과가 오면 그 자동 답이 요약을 받고, 첫 메시지는 결과가 있는 같은 session 을 잇는다")
    void lateResultBeforeFirstMessageStaysInContext() {
        Long roomId = usedRoom(dad);
        clock.set(DAY_TWO);
        ahead.runOnce();
        String session = sessionOf(roomId);
        testResults.offer(roomId, new AutoTurnResult(UUID.randomUUID().toString(), null, "산장 세 곳을 찾았다"));

        TurnHandle handle = turns.open(dad.id(), roomId);
        try {
            assertThat(chat.runDelegationResults(dad, roomId, handle, event -> {
            }, deferred -> {
            })).isPresent();
        } finally {
            turns.close(handle);
        }

        assertThat(lastTurn().sessionId()).isEqualTo(session);
        assertThat(lastTurn().input())
            .contains(CARRIED)
            .contains("등산 준비를 이야기했다")
            .contains("산장 세 곳을 찾았다")
            .as("Control Plane 이 정한 글을 사용자 메시지로 적지 않는다").doesNotContain("[사용자 메시지]");

        chat.send(dad, roomId, "두 번째 산장으로", null);

        assertThat(summaryRequests()).hasSize(1);
        assertThat(lastTurn().sessionId()).isEqualTo(session);
        assertThat(lastTurn().input()).doesNotContain(CARRIED);
    }


    @Test
    @DisplayName("자정을 넘겨 도는 답이 있으면 건너뛰고, 그 답이 끝난 뒤 답까지 든 session 을 요약한다")
    void answerFinishedAfterMidnightIsSummarizedToo() {
        Long roomId = usedRoom(dad);
        clock.set(DAY_ONE.plus(Duration.ofHours(13)));
        stub().beforeAwait(() -> {
            clock.set(DAY_TWO);
            ahead.runOnce();
        });

        chat.send(dad, roomId, "밤새 찾아 줘", null);

        assertThat(summaryRequests()).as("답이 도는 동안에는 요약하지 않는다").isEmpty();
        String oldSession = sessionOf(roomId);
        assertThat(lastTurn().sessionId()).isEqualTo(oldSession);
        stub().beforeAwait(() -> {
        });

        ahead.runOnce();

        assertThat(summaryRequests()).singleElement().satisfies(summary -> assertThat(summary.sessionId()).isEqualTo(oldSession));
        assertThat(sessionOf(roomId)).isNotEqualTo(oldSession);
        assertThat(messages.findByConversationIdOrderByIdAsc(roomId))
            .extracting(ChatMessage::role)
            .as("늦게 끝난 답이 요약 줄보다 앞에 있다")
            .containsExactly(MessageRole.USER, MessageRole.ASSISTANT, MessageRole.USER, MessageRole.ASSISTANT, MessageRole.SYSTEM);
    }


    @Test
    @DisplayName("요약 뒤 첫 메시지 전에 알림 줄이 많이 쌓여도 첫 메시지가 요약을 찾아 붙인다")
    void summaryIsFoundBehindManyNotices() {
        Long roomId = usedRoom(dad);
        clock.set(DAY_TWO);
        ahead.runOnce();
        for (int i = 0; i < 45; i++) {
            messages.save(ChatMessage.fromSystem(roomId, "합성 알림 " + i, clock.instant()));
        }

        chat.send(dad, roomId, "그중 제일 싼 걸로", null);

        assertThat(lastTurn().input()).contains(CARRIED).contains("등산 준비를 이야기했다");
    }


    @Test
    @DisplayName("미리 요약하는 동안 첫 메시지를 보내면 대화가 바쁘다고 답하고, 요약이 끝난 뒤 보내면 한 번 만든 요약으로 잇는다")
    void firstMessageDuringAheadDoesNotRollTwice() {
        Long roomId = usedRoom(dad);
        String oldSession = sessionOf(roomId);
        clock.set(DAY_TWO);
        AtomicInteger busy = new AtomicInteger();
        stub().beforeAwait(() -> {
            assertThatThrownBy(() -> chat.send(dad, roomId, "그중 제일 싼 걸로", null))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_BUSY));
            busy.incrementAndGet();
        });

        ahead.runOnce();

        assertThat(busy).as("요약을 기다리는 사이에 보냈다").hasValue(1);
        assertThat(sessionOf(roomId)).isNotEqualTo(oldSession);
        stub().beforeAwait(() -> {
        });

        chat.send(dad, roomId, "그중 제일 싼 걸로", null);

        assertThat(summaryRequests()).hasSize(1);
        assertThat(notices(roomId)).hasSize(1);
        assertThat(lastTurn().input()).contains(CARRIED);
    }


    @Test
    @DisplayName("미리 요약하는 동안 화면이 대기 메시지로 넣은 첫 메시지는 요약이 끝나는 대로 요약을 받아 이어서 간다")
    void messageQueuedDuringAheadIsSentAfterwards() throws InterruptedException {
        Long roomId = usedRoom(dad);
        clock.set(DAY_TWO);
        stub().beforeAwait(() -> {
            stub().beforeAwait(() -> {
            });
            pending.afterAppend(pending.append(dad, roomId, "그중 제일 싼 걸로", null, TextSource.PERSON, null, false));
            assertThat(summaryRequests()).hasSize(1);
        });

        ahead.runOnce();
        background.awaitIdle(Duration.ofSeconds(20));

        assertThat(summaryRequests()).hasSize(1);
        assertThat(lastTurn().sessionId()).isEqualTo(sessionOf(roomId));
        assertThat(lastTurn().input()).contains(CARRIED).endsWith("그중 제일 싼 걸로");
        assertThat(messages.findByConversationIdOrderByIdAsc(roomId))
            .extracting(ChatMessage::role)
            .containsExactly(MessageRole.USER, MessageRole.ASSISTANT, MessageRole.SYSTEM, MessageRole.USER, MessageRole.ASSISTANT);
    }


    @Test
    @DisplayName("첫 메시지가 요약하는 동안 예약 작업이 돌아도 요약과 날 넘김은 한 번이다")
    void aheadDuringFirstMessageDoesNotRollTwice() {
        Long roomId = usedRoom(dad);
        clock.set(DAY_TWO);
        AtomicInteger ran = new AtomicInteger();
        stub().beforeAwait(() -> {
            ahead.runOnce();
            ran.incrementAndGet();
        });

        chat.send(dad, roomId, "그중 제일 싼 걸로", null);
        ahead.runOnce();

        assertThat(ran).as("요약과 답을 기다리는 사이에 한 번씩 돌았다").hasValue(2);
        assertThat(summaryRequests()).hasSize(1);
        assertThat(notices(roomId)).hasSize(1);
        assertThat(lastTurn().sessionId()).isEqualTo(sessionOf(roomId));
    }


    @ParameterizedTest(name = "둘째 답이 카드를 가리킨 답장: {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("날이 바뀐 뒤 첫 글로 카드에 답해 요약하는 동안 온 같은 카드의 답은 새 요청으로 본다")
    void secondCardAnswerDuringFirstMessageSummaryIsNewRequest(boolean pointsToCard) throws InterruptedException {
        Long roomId = usedRoom(dad);
        AgentExecution run = executions.findFirstByConversationIdOrderByIdDesc(roomId).orElseThrow();
        ChatMessage card = messages.save(ChatMessage.fromAssistant(roomId,
            "<ask>\n<question header=\"가게\">어디서 살까요?</question>\n<option>마트</option>\n<option>시장</option>\n</ask>", run.id(), clock.instant()));
        clock.set(DAY_TWO);
        List<PendingMessage> second = new ArrayList<>();
        stub().beforeAwait(() -> {
            stub().beforeAwait(() -> {
            });
            assertThat(summaryRequests()).as("첫 답을 저장하기 전 요약하는 중이다").hasSize(1);
            assertThat(messages.findByConversationIdOrderByIdAsc(roomId).getLast().id()).isEqualTo(card.id());
            assertThat(turns.findByConversation(roomId).orElseThrow().cardAnswer().executionId()).as("첫 답은 이어 하기다").isEqualTo(run.id());
            second.addAll(pending.enqueue(dad, roomId, "가게: 시장", false, pointsToCard ? card.id() : null, PlanEdit.NONE, TextSource.PERSON, null,
                card.id()).items());
        });

        chat.stream(dad, roomId, "가게: 마트", null, List.of(), null, null, PlanEdit.NONE, TextSource.PERSON, null, card.id(), event -> {
        });
        background.awaitIdle(Duration.ofSeconds(20));

        assertThat(second).singleElement().satisfies(item -> assertThat(item.followed().executionId()).isNull());
    }


    @Test
    @DisplayName("같은 옛 session 을 읽은 두 쪽이 함께 요약해도 하나만 저장하고, 진 쪽은 저장된 session 을 따른다")
    void twoRollsOfSameSessionSaveOnce() {
        Long roomId = usedRoom(dad);
        clock.set(DAY_TWO);
        Conversation first = conversations.findById(roomId).orElseThrow();
        Conversation second = conversations.findById(roomId).orElseThrow();
        Agent agent = agents.findById(first.agentId()).orElseThrow();
        List<ChatMessage> published = new ArrayList<>();
        stub().beforeAwait(() -> {
            stub().beforeAwait(() -> {
            });
            roomContext.rollIfNewDay(dad, agent, second, false, published::add);
        });

        roomContext.rollIfNewDay(dad, agent, first, false, published::add);

        assertThat(summaryRequests()).as("두 쪽 모두 요약을 불렀다").hasSize(2);
        assertThat(notices(roomId)).hasSize(1);
        assertThat(published).hasSize(1);
        assertThat(sessionOf(roomId)).isEqualTo(second.hermesSessionId());
        assertThat(first.hermesSessionId()).isEqualTo(second.hermesSessionId());
        assertThat(first.hermesRootSessionId()).isEqualTo(second.hermesRootSessionId());
    }


    @Test
    @DisplayName("답을 받지 못한 질문으로 끝난 방은 미리 요약하지 않아 다시 시도할 수 있고, 다음 메시지가 요약한다")
    void roomEndingWithUnansweredQuestionIsSkipped() {
        Long roomId = usedRoom(dad);
        turnFails.set(true);
        assertThatThrownBy(() -> chat.send(dad, roomId, "준비물은?", null)).isInstanceOf(ApiException.class);
        turnFails.set(false);
        clock.set(DAY_TWO);

        ahead.runOnce();

        assertThat(summaryRequests()).isEmpty();
        assertThat(messages.findByConversationIdOrderByIdAsc(roomId).getLast().role()).isEqualTo(MessageRole.USER);

        chat.send(dad, roomId, "다시 물어볼게", null);

        assertThat(summaryRequests()).hasSize(1);
        assertThat(lastTurn().input()).contains(CARRIED);
    }


    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "로그인 카드가 열린 방, , LOGIN",
        "연결 카드가 열린 방, , CONNECTION",
        "결제 카드가 열린 방, SUCCEEDED, PAYMENT",
        "승인을 기다리는 카드가 있는 방, PENDING, ",
    })
    @DisplayName("사용자의 답을 기다리는 카드가 열린 방은 자정 뒤에도 옛 session 에 두어 카드를 마치면 하던 일을 잇고, 카드가 닫히면 다음 차례에 넘긴다")
    void roomWithOpenCardIsKept(String name, String status, String need) {
        Long roomId = usedRoom(dad);
        String oldSession = sessionOf(roomId);
        openCard(roomId, status, need);
        clock.set(DAY_TWO);

        ahead.runOnce();

        assertThat(summaryRequests()).as(name).isEmpty();
        assertThat(sessionOf(roomId)).isEqualTo(oldSession);
        assertThat(notices(roomId)).isEmpty();
        assertThat(turns.markOf(roomId).running()).isFalse();

        jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, status = 'SUCCEEDED' WHERE conversation_id = ?",
            Timestamp.from(DAY_TWO), roomId);
        ahead.runOnce();

        assertThat(summaryRequests()).hasSize(1);
        assertThat(sessionOf(roomId)).isNotEqualTo(oldSession);
    }


    @ParameterizedTest(name = "{0}")
    @CsvSource({"로그인 카드, , LOGIN", "결제 카드, SUCCEEDED, PAYMENT", "승인 카드, PENDING, "})
    @DisplayName("카드를 둔 채 첫 메시지로 날을 넘긴 방은 다음 날 미리 넘긴다")
    void cardLeftInPreviousSessionDoesNotKeepRoom(String name, String status, String need) {
        Long roomId = usedRoom(dad);
        openCard(roomId, status, need);
        clock.set(DAY_TWO);
        ahead.runOnce();
        chat.send(dad, roomId, "카드는 나중에 할게", null);
        String secondSession = sessionOf(roomId);
        assertThat(summaryRequests()).as("카드가 열려 있어 첫 메시지가 넘겼다").hasSize(1);
        clock.set(DAY_TWO.plus(Duration.ofDays(1)));

        ahead.runOnce();

        assertThat(summaryRequests()).as(name).hasSize(2);
        assertThat(sessionOf(roomId)).isNotEqualTo(secondSession);
    }


    @Test
    @DisplayName("시작 전인 계획 카드가 있는 방은 넘기지 않고, 계획의 기한이 지나면 넘긴다")
    void roomWithOpenPlanIsKeptUntilExpiry() {
        Long roomId = usedRoom(dad);
        String oldSession = sessionOf(roomId);
        AgentExecution origin = executions.findFirstByConversationIdOrderByIdDesc(roomId).orElseThrow();
        DelegatedSubtask plan = subtasks.save(DelegatedSubtask.waiting(null, 0, UUID.randomUUID().toString(), dad.id(), roomId, origin.id(),
            null, origin.agentId(), "산장 찾기", "산장을 찾는다", List.of(), "ahead-plan", null, clock.instant()).planned("{}", clock.instant()));
        try {
            clock.set(DAY_TWO);
            ahead.runOnce();
            assertThat(summaryRequests()).isEmpty();
            assertThat(sessionOf(roomId)).isEqualTo(oldSession);

            clock.set(DAY_ONE.plus(Duration.ofHours(24)));
            ahead.runOnce();
            assertThat(summaryRequests()).hasSize(1);
            assertThat(sessionOf(roomId)).isNotEqualTo(oldSession);
        } finally {
            subtasks.deleteById(plan.id());
        }
    }


    @Test
    @DisplayName("밤에 띄운 로그인 카드를 자정 뒤에 마치면 이어 가는 답이 요약 없이 도구 결과가 있는 옛 session 에서 돈다")
    void loginContinuationAfterMidnightStaysInOldSession() {
        Long roomId = usedRoom(dad);
        String oldSession = sessionOf(roomId);
        openCard(roomId, null, "LOGIN");
        clock.set(DAY_TWO);
        ahead.runOnce();

        TurnHandle handle = turns.open(dad.id(), roomId);
        try {
            chat.runContinuation(dad, roomId, handle, "로그인을 마쳤어요", executions.findAll().getFirst().id(), event -> {
            });
        } finally {
            turns.close(handle);
        }

        assertThat(lastTurn().sessionId()).isEqualTo(oldSession);
        assertThat(lastTurn().input()).contains("로그인을 마쳤어요").doesNotContain(CARRIED);
    }


    @Test
    @DisplayName("다른 방에 카드가 열려 있어도 카드가 없는 보통 방은 넘긴다")
    void openCardKeepsOnlyItsRoom() {
        Long kept = usedRoom(dad);
        String keptSession = sessionOf(kept);
        openCard(kept, null, "LOGIN");
        Long plain = usedRoom(person("mom"));
        String plainSession = sessionOf(plain);
        clock.set(DAY_TWO);

        ahead.runOnce();

        assertThat(sessionOf(kept)).isEqualTo(keptSession);
        assertThat(sessionOf(plain)).isNotEqualTo(plainSession);
        assertThat(summaryRequests()).singleElement().satisfies(summary -> assertThat(summary.sessionId()).isEqualTo(plainSession));
    }


    @Test
    @DisplayName("마지막 실행이 실패한 방은 마지막 줄이 비서 답이어도 넘기지 않아 옛 session 에서 다시 시도할 수 있다")
    void roomWhoseLastRunFailedIsKept() {
        Long roomId = usedRoom(dad);
        String oldSession = sessionOf(roomId);
        testResults.offer(roomId, new AutoTurnResult(UUID.randomUUID().toString(), null, "산장 세 곳을 찾았다"));
        turnFails.set(true);
        TurnHandle handle = turns.open(dad.id(), roomId);
        try {
            chat.runDelegationResults(dad, roomId, handle, event -> {
            }, deferred -> {
            });
        } catch (ApiException expected) {
            // 결과를 전하는 답이 실패한 상태를 만든다
        } finally {
            turns.close(handle);
        }
        turnFails.set(false);
        assertThat(lastRunStatus(roomId)).isEqualTo(ExecutionStatus.FAILED);
        assertThat(lastTalk(roomId)).isEqualTo(MessageRole.ASSISTANT);
        clock.set(DAY_TWO);

        ahead.runOnce();

        assertThat(summaryRequests()).isEmpty();
        assertThat(sessionOf(roomId)).isEqualTo(oldSession);
    }


    @Test
    @DisplayName("마지막 답을 중간에 멈춘 방은 쓰다 만 답이 남아 있어도 넘기지 않는다")
    void roomWhoseLastRunStoppedIsKept() {
        Long roomId = usedRoom(dad);
        String oldSession = sessionOf(roomId);
        turnStops.set(true);
        stub().beforeAwait(() -> chat.stop(dad, executions.findFirstByConversationIdOrderByIdDesc(roomId).orElseThrow().id()));
        chat.send(dad, roomId, "준비물은?", null);
        turnStops.set(false);
        stub().beforeAwait(() -> {
        });
        assertThat(lastRunStatus(roomId)).isEqualTo(ExecutionStatus.CANCELLED);
        clock.set(DAY_TWO);

        ahead.runOnce();

        assertThat(summaryRequests()).isEmpty();
        assertThat(sessionOf(roomId)).isEqualTo(oldSession);
    }


    private HermesRunResult answer(HermesRunCommand command) {
        if (command.input().startsWith(SUMMARY_MARK)) {
            return summaryFails.get()
                ? failed("summary-failed-" + answers.incrementAndGet(), command)
                : HermesRunResult.of(
                    "summary-" + answers.incrementAndGet(), command.sessionId(), "completed", "등산 준비를 이야기했다",
                    "model", "provider", SUMMARY_USAGE);
        }
        if (turnFails.get()) {
            return failed("turn-failed-" + answers.incrementAndGet(), command);
        }
        if (turnStops.get()) {
            return HermesRunResult.of(
                "turn-stopped-" + answers.incrementAndGet(), command.sessionId(), "cancelled", "등산화와", "model", "provider",
                TokenUsage.empty());
        }
        return HermesRunResult.of(
            "run-" + answers.incrementAndGet(), command.sessionId(), "completed", "답 " + answers.get(), "model", "provider",
            TokenUsage.empty());
    }


    private static HermesRunResult failed(String runId, HermesRunCommand command) {
        return new HermesRunResult(runId, command.sessionId(), "failed", "", null, null, "failed", TokenUsage.empty());
    }


    /** 그 사람의 기본 대화에서 지금 시각에 한 번 주고받는다. */
    private Long usedRoom(CurrentUser user) {
        Long roomId = rooms.findOrCreate(user).id();
        chat.send(user, roomId, "다음 주에 등산 가", null);
        return roomId;
    }


    /** 그 방의 마지막 실행이 띄운 카드 한 장이다. */
    private void openCard(Long roomId, String status, String need) {
        AgentExecution origin = executions.findFirstByConversationIdOrderByIdDesc(roomId).orElseThrow();
        UUID publicId = UUID.randomUUID();
        Timestamp at = Timestamp.from(clock.instant());
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision,"
                + " passed, status, origin_execution_id, conversation_id, dedupe_key, args_sha256, created_at, handoff_need, handoff_at)"
                + " VALUES (?, ?, ?, ?, 'search_products', 'mcp__ahead_shop__search_products', 'READ',"
                + " 'ALLOWED', TRUE, ?, ?, ?, ?, ?, ?, ?, ?)",
            ByteBuffer.allocate(16).putLong(publicId.getMostSignificantBits()).putLong(publicId.getLeastSignificantBits()).array(),
            origin.userId(), origin.agentId(), CONNECTOR, status, origin.id(), roomId, UUID.randomUUID().toString(), "0".repeat(64), at,
            need, need == null ? null : at);
    }


    private ExecutionStatus lastRunStatus(Long roomId) {
        return executions.findFirstByConversationIdOrderByIdDesc(roomId).orElseThrow().status();
    }


    /** 알림 줄을 뺀 마지막 줄을 쓴 쪽이다. */
    private MessageRole lastTalk(Long roomId) {
        return messages.findByConversationIdOrderByIdAsc(roomId).stream()
            .map(ChatMessage::role)
            .filter(role -> role != MessageRole.SYSTEM)
            .toList()
            .getLast();
    }


    private String sessionOf(Long roomId) {
        return conversations.findById(roomId).orElseThrow().hermesSessionId();
    }


    private List<String> notices(Long roomId) {
        return messages.findByConversationIdOrderByIdAsc(roomId).stream()
            .filter(message -> message.role() == MessageRole.SYSTEM)
            .map(ChatMessage::content)
            .toList();
    }


    private List<HermesRunCommand> summaryRequests() {
        return stub().received().stream().filter(command -> command.input().startsWith(SUMMARY_MARK)).toList();
    }


    /** 요약이 아닌 마지막 실행이다. */
    private HermesRunCommand lastTurn() {
        return stub().received().stream().filter(command -> !command.input().startsWith(SUMMARY_MARK)).toList().getLast();
    }


    /** 대화에 붙지 않은 실행 줄이다. */
    private List<AgentExecution> detached() {
        return executions.findAll().stream().filter(execution -> execution.conversationId() == null).toList();
    }


    /** 허용 목록의 사람과 사용자, 그 사람의 기본 profile 을 가리키는 첫 에이전트를 만든다. */
    private CurrentUser person(String name) {
        String profile = "ahead-" + name + "-" + UUID.randomUUID();
        savedPeople.add(people.save(AllowedPerson.of(profile + "@example.com", name, profile)));
        AppUser user = users.save(AppUser.of(profile + "@example.com", name, 1L, UserRole.MEMBER));
        agents.save(Agent.of(
            profile,
            "비서",
            profile,
            "http://agent-runtime.test/p/" + profile,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            user.id()));
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }
}
