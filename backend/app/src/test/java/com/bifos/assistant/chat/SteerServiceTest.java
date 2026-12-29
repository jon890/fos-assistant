package com.bifos.assistant.chat;

import com.bifos.assistant.chat.conversation.domain.type.PendingJudgment;
import com.bifos.assistant.chat.nextturn.application.MidTurnJudgeService;
import com.bifos.assistant.testsupport.MidTurnTestUsersList;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.attachment.infra.repository.ChatAttachmentRepository;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.type.SteerChild;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.nextturn.application.NextTurnDispatcher;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.nextturn.application.SteerService;
import com.bifos.assistant.chat.turn.application.TurnSteers;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.dto.SkillCommand;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.runtime.application.dto.SteerOutcome;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.hermes.infra.client.HermesRunEventStream;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.skill.library.application.dto.SkillList;
import com.bifos.assistant.skill.library.application.dto.SkillListItem;
import com.bifos.assistant.skill.library.application.dto.SkillSource;
import com.bifos.assistant.skill.library.application.service.SkillService;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.PendingQueueFixtures;
import com.bifos.assistant.testsupport.SwitchableOpenWorks;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 답이 도는 중 입력창 글을 도는 루트 실행에 끼워 넣는지 본다(ADR-20261116 / run-steer).
 *
 * <p>도는 turn 은 대역 Hermes 의 완료 기다림에서 붙잡는다. 제출은 끝나 루트 run 이 적힌 뒤다.
 */
@BackendIntegrationTest
class SteerServiceTest {

    @Autowired
    private MidTurnTestUsersList midTurnUsers;

    @Autowired
    private MidTurnJudgeService judges;

    @Autowired
    private SteerService steerService;

    @Autowired
    private TurnSteers steers;

    @Autowired
    private SkillService skillService;

    @Autowired
    private SwitchableOpenWorks openWorks;

    private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);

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

    private CurrentUser dad;
    private Conversation conversation;
    private CountDownLatch release;
    private Thread running;
    private final List<ChatEvent> received = new CopyOnWriteArrayList<>();
    private Runnable unsubscribe = () -> {
    };


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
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
        midTurnUsers.enable(dad.id());
        Agent chief = primaries.make(dad, agents.save(agent("dad", "비서", dad.id())));
        conversation = conversations.save(Conversation.startedForRoom(dad.id(), "대화", chief.id(), Instant.now()));
        stub().willReturn(result("run", "답"));
        release = new CountDownLatch(1);
        received.clear();
        unsubscribe = hub.subscribe(conversation.id(), received::add);
    }


    @AfterEach
    void tearDown() throws InterruptedException {
        unsubscribe.run();
        if (running != null) {
            finish(running);
        }
        stub().beforeAwait(() -> {
        });
        awaitAllIdle();
        PendingQueueFixtures.clearAll(jdbc);
    }


    @Test
    @DisplayName("Hermes 가 받으면 대기 글이 빠지고 답 앞에 전달됨 말풍선이 남으며 대화 단위 사건이 나간다")
    void acceptedSteerLeavesDeliveredBubble() throws InterruptedException {
        Thread running = startRunningTurn("질문");
        Long executionId = handle().getExecutionId();

        pending.enqueue(dad, conversation.id(), "2만원 이하로", true);

        awaitJudged();

        assertThat(stub().steered()).extracting(StubHermesRunsClient.SteerRequest::text).containsExactly("2만원 이하로");
        assertThat(stub().steered().getFirst().runId()).isEqualTo("run");
        assertThat(pendingRows.read(conversation.id()).isEmpty()).isTrue();
        ChatMessage bubble = steerBubbles().getFirst();
        assertThat(bubble.steerState()).isEqualTo(SteerState.DELIVERED);
        assertThat(bubble.steerExecutionId()).isEqualTo(executionId);
        assertThat(bubble.executionId()).as("사용자 줄의 execution_id 는 비어 있다").isNull();
        assertThat(bubble.content()).isEqualTo("2만원 이하로");
        ChatEvent event = received.stream().filter(it -> "steer".equals(it.type())).findFirst().orElseThrow();
        assertThat(event.messageId()).isEqualTo(bubble.id());
        assertThat(event.executionId()).isEqualTo(executionId);
        assertThat(event.steer().state()).isEqualTo("DELIVERED");

        finish(running);
        assertThat(stub().received()).as("받은 글로 다음 turn 을 열지 않는다").hasSize(1);
    }


    @Test
    @DisplayName("Hermes 가 409 로 받지 않으면 글은 대기 줄에 남고 turn 이 끝난 뒤 다음 turn 으로 간다")
    void rejectedSteerKeepsMessageQueued() throws InterruptedException {
        stub().willSteer(SteerOutcome.REJECTED);
        Thread running = startRunningTurn("질문");

        pending.enqueue(dad, conversation.id(), "창가로", true);

        awaitJudged();

        PendingMessages queue = pendingRows.read(conversation.id());
        assertThat(queue.items()).extracting(PendingMessage::content).containsExactly("창가로");
        assertThat(queue.blockedBySteering()).isFalse();
        assertThat(steerBubbles()).isEmpty();

        finish(running);
        awaitUntil("다음 turn", () -> stub().received().size() == 2);
        awaitIdle();
        assertThat(stub().received().get(1).input()).endsWith("창가로");
    }


    @Test
    @DisplayName("받았는지 모르면 확인 못 함 말풍선을 남기고 같은 글을 말풍선 번호를 붙여 멈춘 대기 줄에 둔다")
    void unknownSteerHoldsCarriedMessage() throws InterruptedException {
        stub().willSteer(SteerOutcome.UNKNOWN);
        Thread running = startRunningTurn("질문");

        pending.enqueue(dad, conversation.id(), "그거 말고 위 것", true);

        awaitJudged();

        ChatMessage bubble = steerBubbles().getFirst();
        assertThat(bubble.steerState()).isEqualTo(SteerState.UNCONFIRMED);
        PendingMessages queue = pendingRows.read(conversation.id());
        assertThat(queue.held()).isTrue();
        assertThat(queue.items()).extracting(PendingMessage::messageId).containsExactly(bubble.id());

        finish(running);
        assertThat(stub().received()).as("멈춘 글은 사람이 고르기 전에 보내지 않는다").hasSize(1);
    }


    @Test
    @DisplayName("받은 뒤 저장이 실패해도 끼우는 중이 남지 않고 다음 turn 을 정할 때 확인 못 함으로 정리한다")
    void saveFailureAfterSteerDoesNotLeaveSteering() throws InterruptedException {
        Thread running = startRunningTurn("질문");
        String[] saved = new String[1];
        stub().beforeSteer(() -> {
            // 받은 응답을 저장하는 순간 대기 줄을 읽지 못하게 깨 둔다.
            saved[0] = jdbc.queryForObject(
                "SELECT pending_messages FROM conversation WHERE id = ?", String.class, conversation.id());
            jdbc.update("UPDATE conversation SET pending_messages = ? WHERE id = ?", "{\"version\":9}", conversation.id());
        });

        try {
            pending.enqueue(dad, conversation.id(), "저장 실패할 글", true);
            awaitJudged();
        } catch (RuntimeException ignored) {
            // 깨진 대기 줄을 응답으로 읽다 실패한다. 단언은 아래에서 한다.
        }
        assertThat(steerBubbles()).as("받은 응답의 말풍선은 저장되지 않았다").isEmpty();

        jdbc.update("UPDATE conversation SET pending_messages = ? WHERE id = ?", saved[0], conversation.id());
        assertThat(pendingRows.read(conversation.id()).blockedBySteering()).isTrue();
        dispatcher.tryNext(conversation.id());

        assertThat(steerBubbles()).extracting(ChatMessage::steerState).containsExactly(SteerState.UNCONFIRMED);
        PendingMessages queue = pendingRows.read(conversation.id());
        assertThat(queue.blockedBySteering()).isFalse();
        assertThat(queue.held()).isTrue();
        finish(running);
    }


    @Test
    @DisplayName("대기 줄에 앞 글이 있어도 새 글을 판단해 방향 바꾸기면 도는 답에 넣고 앞 글은 대기 줄에 남는다")
    void judgesNewTextEvenWhenQueueHasItems() throws InterruptedException {
        Thread running = startRunningTurn("질문");

        pending.enqueue(dad, conversation.id(), "앞 글", false);
        pending.enqueue(dad, conversation.id(), "뒤 글", true);
        awaitJudged();

        assertThat(stub().steered()).extracting(StubHermesRunsClient.SteerRequest::text).containsExactly("뒤 글");
        assertThat(stub().judged().getFirst().input()).as("판단 입력에 앞 대기 글이 든다").contains("앞 글");
        assertThat(pendingRows.read(conversation.id()).items()).extracting(PendingMessage::content).containsExactly("앞 글");
        finish(running);
    }


    @Test
    @DisplayName("앞 대기 글을 고치는 말이라 새 요청으로 판단하면 넣지 않고 앞 글 뒤에 나중에로 둔다")
    void newRequestStaysBehindQueuedText() throws InterruptedException {
        Thread running = startRunningTurn("질문");
        stub().willJudge("{\"intent\":\"new\",\"ambiguous\":false,\"stop\":null,\"followUp\":false}");

        pending.enqueue(dad, conversation.id(), "앞 글", false);
        pending.enqueue(dad, conversation.id(), "앞 글은 빼고", true);
        awaitJudged();

        assertThat(stub().steered()).isEmpty();
        assertThat(pendingRows.read(conversation.id()).items()).extracting(PendingMessage::content, PendingMessage::judgment)
            .containsExactly(tuple("앞 글", null), tuple("앞 글은 빼고", PendingJudgment.LATER));
        finish(running);
    }


    @Test
    @DisplayName("두 창이 잇달아 보내면 받은 순서대로 하나씩 판단해 차례로 도는 답에 넣는다")
    void judgesTwoWindowsInOrder() throws InterruptedException {
        Thread running = startRunningTurn("질문");
        stub().beforeSteer(() -> {
            stub().beforeSteer(() -> {
            });
            // 첫 글을 넣는 사이 들어온 둘째 글은 판단 차례를 기다린다
            pending.enqueue(dad, conversation.id(), "둘째 창 글", true);
        });

        pending.enqueue(dad, conversation.id(), "첫째 창 글", true);
        awaitUntil("두 글의 판단", () -> stub().steered().size() == 2);
        awaitJudged();

        assertThat(stub().steered()).extracting(StubHermesRunsClient.SteerRequest::text).containsExactly("첫째 창 글", "둘째 창 글");
        assertThat(stub().judged()).hasSize(2);
        assertThat(stub().judged().get(1).input()).as("뒤 글의 판단 입력에 앞 글과 그 결과가 든다").contains("첫째 창 글", "DELIVERED");
        finish(running);
    }


    @Test
    @DisplayName("입력창 표시가 없거나 스킬 커맨드면 끼우지 않는다")
    void doesNotSteerWithoutRequestOrForSkillCommand() throws InterruptedException {
        Thread running = startRunningTurn("질문");

        pending.enqueue(dad, conversation.id(), "카드 답", false);
        assertThat(stub().steered()).isEmpty();
        pending.cancel(dad, conversation.id(), pendingRows.read(conversation.id()).items().getFirst().id());

        doReturn(new SkillList(List.of(new SkillListItem("summary", "", SkillSource.UPLOADED, true, null)), false, true, 30))
            .when(skillService).commandList(argThat(agent -> agent != null && conversation.agentId().equals(agent.id())));
        pending.enqueue(dad, conversation.id(), "이 대화를 /summary 정리해 줘", true);

        awaitJudged();
        assertThat(stub().steered()).isEmpty();
        finish(running);
    }


    @Test
    @DisplayName("스킬 목록을 읽지 못하면 /이름 이 든 글은 도는 답에 끼우지 않고 대기열에 두었다가, 목록이 돌아온 뒤 다음 차례에 스킬과 함께 보낸다")
    void keepsMessageInQueueWhenSkillListIsUnavailable() throws InterruptedException {
        Thread running = startRunningTurn("질문");
        doThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "skill list unavailable"))
            .when(skillService).commandList(argThat(agent -> agent != null && conversation.agentId().equals(agent.id())));

        pending.enqueue(dad, conversation.id(), "이 대화를 /summary 정리해 줘", true);

        awaitJudged();
        assertThat(stub().steered()).isEmpty();
        assertThat(pendingRows.read(conversation.id()).items()).hasSize(1);
        assertSentWithSkillAfter(running);
    }


    @ParameterizedTest(name = "스킬 목록을 읽을 수 있음 {0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("답을 준비하는 중에 스킬을 부르는 글을 보내도 준비하던 답이 끝나고, 그 글은 판단하지 않고 대기열에 두었다가 다음 차례에 스킬과 함께 보낸다")
    void skillMessageWhilePreparingDoesNotHoldTurn(boolean readable) throws InterruptedException {
        (readable ? doReturn(new SkillList(List.of(new SkillListItem("summary", "", SkillSource.UPLOADED, true, null)), false, true, 30))
            : doThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "skill list unavailable")))
                .when(skillService).commandList(argThat(agent -> agent != null && conversation.agentId().equals(agent.id())));
        CountDownLatch preparing = new CountDownLatch(1);
        CountDownLatch gate = release;
        openWorks.beforeList(() -> {
            preparing.countDown();
            try {
                gate.await(WAIT_LIMIT.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
        running = Thread.ofVirtual().start(() -> chat.stream(dad, conversation.id(), "질문", null, event -> {
        }));
        assertThat(preparing.await(WAIT_LIMIT.toMillis(), TimeUnit.MILLISECONDS)).as("답을 준비하는 중").isTrue();
        assertThat(executions.findAll()).as("아직 실행 번호가 없다").isEmpty();

        pending.enqueue(dad, conversation.id(), "이 대화를 /summary 정리해 줘", true);

        assertThat(pendingRows.read(conversation.id()).items()).singleElement()
            .satisfies(item -> assertThat(item.judgment()).as("판단 표시").isNull());
        assertSentWithSkillAfter(running);
        assertThat(stub().judged()).isEmpty();
    }


    /** 스킬 목록을 읽을 수 있게 된 뒤 도는 답이 끝나면, 기다리던 글이 다음 차례에 스킬 커맨드로 나간다. */
    private void assertSentWithSkillAfter(Thread running) throws InterruptedException {
        doReturn(new SkillList(List.of(new SkillListItem("summary", "", SkillSource.UPLOADED, true, null)), false, true, 30))
            .when(skillService).commandList(argThat(agent -> agent != null && conversation.agentId().equals(agent.id())));
        finish(running);
        awaitUntil("기다리던 글의 차례", () -> stub().received().size() == 2);
        awaitIdle();
        assertThat(stub().received().getLast().input()).endsWith(new SkillCommand("summary", "이 대화를  정리해 줘").hermesInput());
        assertThat(pendingRows.read(conversation.id()).items()).isEmpty();
    }


    @Test
    @DisplayName("예약 turn 이나 이미 정리한 turn 에는 끼우지 않는다")
    void doesNotSteerIntoScheduledOrSettledTurn() throws InterruptedException {
        Thread running = startRunningTurn("질문");
        TurnHandle handle = handle();

        turns.markIntent(handle, new TurnIntent.Scheduled("예약 작업"));
        pending.enqueue(dad, conversation.id(), "예약 중 글", true);
        awaitJudged();
        assertThat(stub().steered()).isEmpty();
        pending.cancel(dad, conversation.id(), pendingRows.read(conversation.id()).items().getFirst().id());

        turns.markIntent(handle, new TurnIntent.Fresh(List.of()));
        steers.nextRunStarting(handle);
        pending.enqueue(dad, conversation.id(), "정리 뒤 글", true);
        awaitJudged();
        assertThat(stub().steered()).isEmpty();
        finish(running);
    }


    @Test
    @DisplayName("로그인을 마치고 이어 가는 turn 에도 사용자 글을 끼운다")
    void steersIntoLoginContinuation() throws InterruptedException {
        Thread running = startRunningTurn("질문");
        turns.markIntent(handle(), new TurnIntent.LoginContinuation(1L));

        pending.enqueue(dad, conversation.id(), "최근 3개월만", true);

        awaitJudged();

        assertThat(stub().steered()).extracting(StubHermesRunsClient.SteerRequest::text).containsExactly("최근 3개월만");
        assertThat(steerBubbles()).singleElement().extracting(ChatMessage::steerState).isEqualTo(SteerState.DELIVERED);
        finish(running);
    }


    @Test
    @DisplayName("하위 에이전트가 돌면 SUBAGENT, 맡긴 실행만 돌면 DELEGATION 을 말풍선에 적는다")
    void recordsChildKind() throws InterruptedException {
        Thread running = startRunningTurn("질문");
        TurnHandle handle = handle();

        turns.subagentStarted(handle);
        pending.enqueue(dad, conversation.id(), "첫 글", true);
        awaitJudged();
        turns.subagentCompleted(handle);
        // 도는 루트 줄에 위임 키를 붙여 그 대화에 도는 맡긴 실행이 있는 것처럼 만든다.
        jdbc.update("UPDATE agent_execution SET delegation_key = 'k' WHERE id = ?", handle.getExecutionId());
        pending.enqueue(dad, conversation.id(), "둘째 글", true);
        awaitJudged();

        assertThat(steerBubbles()).extracting(ChatMessage::steerChild)
            .containsExactly(SteerChild.SUBAGENT, SteerChild.DELEGATION);
        jdbc.update("UPDATE agent_execution SET delegation_key = NULL WHERE id = ?", handle.getExecutionId());
        finish(running);
    }


    @Test
    @DisplayName("끼우는 중인 글은 취소할 수 없고 그 줄은 다음 turn 을 붙잡는다")
    void steeringMessageCannotBeCancelledAndHoldsNextTurn() {
        pendingRows.change(conversation.id(), queue -> {
            PendingMessages appended = queue.append("끼우는 중", Instant.now());
            return appended.withSteering(appended.items().getLast().id(), true);
        });
        Long id = pendingRows.read(conversation.id()).items().getFirst().id();

        assertThatThrownBy(() -> pending.cancel(dad, conversation.id(), id))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.CONVERSATION_BUSY);
        dispatcher.tryNext(conversation.id());
        assertThat(stub().received()).as("끼우는 중인 줄로 연 turn").isEmpty();
    }


    @Test
    @DisplayName("기능이 그 사용자에게 꺼져 있으면 끼울 수 없다고 본다")
    void disabledSettingNeverSteers() {
        midTurnUsers.clear();

        assertThat(steerService.judgeRoot(conversation, "글", true)).isEmpty();
    }


    /** 사건 스트림이 관측 상태를 저장한 뒤 결과 조회에 도착할 때까지 기다린다. */
    private Thread startRunningTurn(String text) throws InterruptedException {
        CountDownLatch awaitingResult = new CountDownLatch(1);
        CountDownLatch gate = release;
        stub().beforeAwait(() -> {
            try {
                awaitingResult.countDown();
                gate.await();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
        running = Thread.ofVirtual().start(() -> {
            try {
                chat.stream(dad, conversation.id(), text, null, event -> {
                });
            } catch (ApiException ignored) {
                // 단언은 이력과 대기 줄로 한다.
            }
        });
        assertThat(awaitingResult.await(WAIT_LIMIT.toMillis(), TimeUnit.MILLISECONDS)).as("결과 조회 진입").isTrue();
        return running;
    }


    private void finish(Thread running) throws InterruptedException {
        release.countDown();
        assertThat(running.join(WAIT_LIMIT)).as("검사가 띄운 turn 종료").isTrue();
        this.running = null;
        awaitIdle();
    }


    private TurnHandle handle() {
        return turns.findByConversation(conversation.id()).orElseThrow();
    }


    private List<ChatMessage> steerBubbles() {
        return messages.findByConversationIdOrderByIdAsc(conversation.id()).stream()
            .filter(message -> message.steerState() != null)
            .toList();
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
            ownerId);
    }


    private static HermesRunResult result(String runId, String output) {
        return HermesRunResult.of(runId, "session", "completed", output, "model", "provider", TokenUsage.empty());
    }


    private void awaitAllIdle() {
        conversations.findAll().forEach(it -> awaitUntil(
            "대화 " + it.id() + " 의 turn 종료", () -> !turns.markOf(it.id()).running()));
    }


    private void awaitIdle() {
        awaitUntil("turn 종료", () -> !turns.markOf(conversation.id()).running());
    }


    /** 판단은 요청 밖에서 돈다. 그 대화의 판단 스레드가 끝나고 판단 중 글이 남지 않을 때까지 기다린다. */
    private void awaitJudged() {
        awaitUntil("답 중 글 판단", () -> !judges.judging(conversation.id())
            && pendingRows.read(conversation.id()).items().stream().noneMatch(item -> item.judgment() == PendingJudgment.JUDGING));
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
