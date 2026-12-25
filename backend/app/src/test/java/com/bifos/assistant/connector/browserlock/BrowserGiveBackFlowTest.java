package com.bifos.assistant.connector.browserlock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.application.BrowserAgentTabs;
import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.FakeRemoteScreen;
import com.bifos.assistant.browser.application.RecordingScreenSink;
import com.bifos.assistant.browser.application.dto.BrowserScreenInput;
import com.bifos.assistant.browser.application.dto.BrowserScreenInput.Kind;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.lock.application.BrowserTurnSeats;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwner;
import com.bifos.assistant.shared.concurrent.VirtualThreadBackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.connector.payment.application.PaymentContinuations;
import com.bifos.assistant.connector.payment.application.PaymentFlows;
import com.bifos.assistant.connector.payment.application.PaymentJudgeExecutor;
import com.bifos.assistant.connector.payment.application.PaymentScreens;
import com.bifos.assistant.connector.payment.application.dto.PaymentJudgement;
import java.net.URI;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.lock.application.BrowserHandovers;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.browserlock.application.BrowserGiveBackResumer;
import com.bifos.assistant.chat.turn.application.dto.ConversationDeleted;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.StoppedWorkRelease;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseView;
import com.bifos.assistant.connector.workloop.application.LoginCardExpirySweep;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.login.application.LoginScreens;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.PendingQueueFixtures;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import com.bifos.assistant.mcp.application.port.BrowserTakenNotices;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 「돌려주기」 가 멈춘 일을 이어 가는지 실제 DB 로 본다. 규칙은 {@code docs/features/browser/browser-lock/design.md} 의 「돌려주기와 이어 가기」 와 스펙
 * REQ7, DECISION31, DECISION32 다. 서버가 넣은 글은 대기 줄에 있거나, 이미 다음 turn 이 열려 사람 메시지로 저장됐다.
 */
@BackendIntegrationTest
class BrowserGiveBackFlowTest {

    private static final String PROFILE = "give-back-test";
    private static final String TITLE = "돌려주기 대화";
    private static final String GIVEN_BACK = HandoffNeed.HUMAN_BROWSER.done();

    @Autowired
    BrowserHandovers handovers;

    @Autowired
    HandoffButtons buttons;

    @Autowired
    BrowserOwnership owners;

    @Autowired
    LiveProperties<BrowserProperties> properties;

    @Autowired
    TestClock clock;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    PendingMessageStore pending;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    BrowserTakenNotices takenNotices;

    @Autowired
    BrowserGiveBackResumer resumer;

    @Autowired
    BrowserTurnRequests turnRequests;

    @Autowired
    LoginCardExpirySweep expiry;

    @Autowired
    BrowserLeftTabs leftTabs;

    @Autowired
    LoginScreens loginScreens;

    @Autowired
    StoppedWorkRelease stoppedWork;

    @Autowired
    BrowserTurnSeats turnSeats;

    @Autowired
    BrowserTurns browserTurns;

    @Autowired
    PaymentHandoffs paymentHandoffs;

    @Autowired
    ConnectorHandoffRepository handoffs;

    @Autowired
    TrackingBackgroundTasks background;

    @Autowired
    PaymentFlows payments;

    @Autowired
    PaymentJudgeExecutor judges;

    @Autowired
    PaymentScreens paymentScreens;

    @Autowired
    PaymentContinuations continuations;

    @Autowired
    ChatService chat;

    @Autowired
    TurnCancellation chatTurns;

    @Autowired
    PendingMessageService pendingMessages;

    @Autowired
    DelegatedSubtaskRepository subtasks;

    private AppUser owner;
    private Agent agent;
    private Conversation conversation;
    private AgentExecution origin;
    private Instant now;
    private Long browserId;


    @BeforeEach
    void setUp() {
        cleanup();
        now = Instant.now();
        owner = users.save(AppUser.of("give-back@example.com", "주인", 1L, UserRole.MEMBER));
        agent = McpCallSigner.agentFor(agents, PROFILE);
        // 사람이 이어 쓸 수 있는 기본 대화다. 서버가 넣은 글은 대기 메시지로 간다
        conversation = conversations.save(Conversation.startedForRoom(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(2))));
        origin = executions.save(AgentExecution.builder()
            .userId(owner.id())
            .conversationId(conversation.id())
            .agentId(agent.id())
            .profileName(PROFILE)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .timing(now.minus(Duration.ofMinutes(20)), now.minus(Duration.ofMinutes(10)))
            .build());
        Timestamp started = Timestamp.from(now.minus(Duration.ofHours(1)));
        jdbc.update("INSERT INTO user_browser (user_id, status, profile_key, last_active_at, started_at, created_at, updated_at, version)"
            + " VALUES (?, 'RUNNING', ?, ?, ?, ?, ?, 0)", owner.id(), "c".repeat(64), started, started, started, started);
        browserId = jdbc.queryForObject("SELECT id FROM user_browser WHERE user_id = ?", Long.class, owner.id());
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"다 했어요", "그만두기", "10분 만료"})
    @DisplayName("로그인 카드의 사람 차지가 끝나도 미처리 클릭으로 열린 확인 창에만 답할 수 있다")
    void answersLoginDialogAfterCard(String end) {
        clock.set(now);
        UUID login = card("LOGIN", now.minusSeconds(30));
        FakeRemoteScreen remote = new FakeRemoteScreen();
        remote.autoAck = false;
        try (var screens = new BrowserScreens(remote, new VirtualThreadBackgroundTasks(), new BrowserUsage(),
            new BrowserAgentTabs(), owners, properties)) {
            screens.open(browserId, owner.id(), null, new Target("test", URI.create("http://browser.test")), new RecordingScreenSink());
            assertThat(owners.owner(owner.id())).isEqualTo(BrowserOwner.HUMAN);
            var click = new BrowserScreenInput(Kind.MOUSE, "up", 1, 1, 0, null, null, null, 0, 0);
            screens.input(owner.id(), null, click);
            remote.emit(Map.of("type", "dialog", "generation", 1, "open", true, "kind", "alert", "message", "확인"));
            if ("10분 만료".equals(end)) {
                clock.advance(Duration.ofMinutes(10));
            } else {
                buttons.close(user(), conversation.id(), login, "다 했어요".equals(end) ? HandoffCloseOutcome.DONE : HandoffCloseOutcome.STOP);
                assertThat(outcomeOf(login)).isNotNull();
            }
            assertThat(owners.refreshed(owner.id())).isNotEqualTo(BrowserOwner.HUMAN);
            screens.input(owner.id(), null, click);
            screens.input(owner.id(), null, new BrowserScreenInput(Kind.DIALOG, "accept", 0, 0, 0, null, null, null, 0, 0));
            assertThat(remote.inputs("mouse")).hasSize(1);
            assertThat(remote.inputs("dialog")).hasSize(1);
            remote.ack(2, "done");
            remote.ack(1, "done");
            screens.awaitInputs(owner.id());
        }
    }


    @Test
    @DisplayName("가져가서 멈춘 대화의 답은 돌려주면 사람이 쓰는 중 카드가 닫히고 정해 둔 글이 그 대화의 다음 메시지로 한 번 가며 가져오기가 풀린다")
    void givesBackConversationAnswer() {
        takenAt(now.minus(Duration.ofMinutes(5)));
        UUID card = card("HUMAN_BROWSER", now.minus(Duration.ofMinutes(4)));

        handovers.giveBack(owner.id(), null);

        assertThat(outcomeOf(card)).isEqualTo("DONE");
        assertThat(sent()).filteredOn(text -> text.contains(GIVEN_BACK)).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT human_held_at FROM user_browser WHERE id = ?", Timestamp.class, browserId)).isNull();
    }


    @Test
    @DisplayName("같은 대화에 멈춘 답이 둘이면 돌려주기가 두 카드를 모두 이어 가고, 앞 카드의 글을 사람이 넘어간 것으로 보지 않는다")
    void givesBackTwoCardsInOneConversation() {
        takenAt(now.minus(Duration.ofMinutes(5)));
        AgentExecution second = executions.save(AgentExecution.builder()
            .userId(owner.id())
            .conversationId(conversation.id())
            .agentId(agent.id())
            .profileName(PROFILE)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .timing(now.minus(Duration.ofMinutes(9)), now.minus(Duration.ofMinutes(8)))
            .build());
        UUID first = card("HUMAN_BROWSER", now.minus(Duration.ofMinutes(4)));
        UUID other = card("HUMAN_BROWSER", now.minus(Duration.ofMinutes(3)), second, conversation);

        handovers.giveBack(owner.id(), null);

        assertThat(outcomeOf(first)).isEqualTo("DONE");
        assertThat(outcomeOf(other)).isEqualTo("DONE");
        // 대기 메시지 둘이 다음 turn 에 한 글로 묶여 나갈 수도 있어 글 수가 아니라 넣은 글의 수를 센다
        assertThat(sent().stream().mapToInt(text -> text.split(Pattern.quote(GIVEN_BACK), -1).length - 1).sum()).isEqualTo(2);
    }


    @Test
    @DisplayName("멈춘 뒤 같은 대화에 사람이 새 글을 보냈으면 멈춘 답은 이어 가지 않고 넘어간 것으로 닫는다")
    void movedOnAnswerIsNotContinued() {
        takenAt(now.minus(Duration.ofMinutes(5)));
        UUID card = card("HUMAN_BROWSER", now.minus(Duration.ofMinutes(4)));
        messages.save(ChatMessage.fromUser(conversation.id(), owner.id(), "다른 걸 부탁할게요", now.minus(Duration.ofMinutes(2))));

        handovers.giveBack(owner.id(), null);

        assertThat(outcomeOf(card)).isEqualTo("MOVED_ON");
        assertThat(sent()).noneMatch(text -> text.contains(GIVEN_BACK));
    }


    @Test
    @DisplayName("이번 가져오기 전에 생긴 옛 사람이 쓰는 중 카드는 화면의 돌려주기가 건드리지 않고, 그 카드의 단추로 돌려주면 이어 간다")
    void oldCardOnlyByItsButton() {
        UUID old = card("HUMAN_BROWSER", now.minus(Duration.ofMinutes(30)));
        takenAt(now.minus(Duration.ofMinutes(5)));

        handovers.giveBack(owner.id(), null);
        assertThat(outcomeOf(old)).isNull();

        handovers.giveBack(owner.id(), old);
        assertThat(outcomeOf(old)).isEqualTo("DONE");
        assertThat(sent()).filteredOn(text -> text.contains(GIVEN_BACK)).hasSize(1);
    }


    @Test
    @DisplayName("사람이 쓰는 중 카드의 「다 했어요」 는 그 카드로 하는 돌려주기라 RESUMED 이고 서버가 글을 한 번 넣는다")
    void cardDoneIsGiveBack() {
        takenAt(now.minus(Duration.ofMinutes(5)));
        UUID card = card("HUMAN_BROWSER", now.minus(Duration.ofMinutes(4)));

        HandoffCloseResult result = buttons.close(user(), conversation.id(), card, HandoffCloseOutcome.DONE);

        assertThat(result).isEqualTo(HandoffCloseResult.RESUMED);
        assertThat(outcomeOf(card)).isEqualTo("DONE");
        assertThat(sent()).filteredOn(text -> text.contains(GIVEN_BACK)).hasSize(1);
        // 화면이 말풍선을 그리지 않도록 저장한 글에 카드 표시가 남는다
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id()))
            .filteredOn(message -> message.role() == MessageRole.USER && message.content().contains(GIVEN_BACK))
            .hasSize(1)
            .allSatisfy(message -> assertThat(message.sentParts().parts()).allMatch(part -> Boolean.TRUE.equals(part.card())));
    }


    @Test
    @DisplayName("결제 카드가 열린 동안 누른 돌려주기는 결제했어요와 같은 길로 닫고 주문을 확인해 달라는 글을 넣는다")
    void paymentCardClosesAsPaid() {
        UUID card = card("PAYMENT", now.minus(Duration.ofMinutes(4)));

        handovers.giveBack(owner.id(), null);

        assertThat(outcomeOf(card)).isEqualTo("DONE");
        assertThat(sent()).filteredOn(text -> text.contains("결제를 마쳤어요")).hasSize(1);
    }


    @Test
    @DisplayName("가져간 일의 사람이 쓰는 중 카드는 트리마다 하나이고 이 대화에서 가져왔으면 알림을 보내지 않는다")
    void takenCardOncePerTreeWithoutNoticeHere() {
        handovers.takeOver(owner.id(), conversation.publicId().toString());

        takenNotices.record(origin);
        takenNotices.record(origin);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM connector_action WHERE origin_execution_id = ? AND handoff_need = 'HUMAN_BROWSER'"
            + " AND handoff_closed_at IS NULL", Integer.class, origin.id())).isEqualTo(1);
        assertThat(notices()).isZero();
    }


    @Test
    @DisplayName("한 실행의 도구 여럿이 도는 도중 가져가 함께 끝나도 열린 멈춘 일은 하나다")
    void interruptedToolsLeaveOneCard() {
        handovers.takeOver(owner.id(), conversation.publicId().toString());

        List<CompletableFuture<BrowserTurnAnswer>> tools = Stream.generate(() -> CompletableFuture.supplyAsync(() -> turnRequests.interrupted(origin)))
            .limit(4)
            .toList();

        assertThat(tools).allSatisfy(tool -> assertThat(tool.orTimeout(10, TimeUnit.SECONDS).join().reason()).isEqualTo(BrowserTurnReason.TAKEN));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM connector_action WHERE origin_execution_id = ? AND handoff_need = 'HUMAN_BROWSER'",
            Integer.class, origin.id())).isEqualTo(1);
    }


    @Test
    @DisplayName("다른 대화나 내 브라우저 화면에서 가져갔으면 사람이 쓰는 중 카드의 알림을 한 번 보낸다")
    void takenCardNotifiesWhenTakenElsewhere() {
        handovers.takeOver(owner.id(), null);

        takenNotices.record(origin);

        assertThat(notices()).isEqualTo(1);
    }


    @Test
    @DisplayName("읽기 전용 대화의 멈춘 답은 돌려주면 대기 메시지를 넣지 않고 이어 가는 turn 으로 정해 둔 글을 넣는다")
    void readOnlyConversationContinuesByTurn() {
        Conversation readOnly = conversations.save(Conversation.startedBy(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(1))));
        AgentExecution stopped = executions.save(AgentExecution.builder()
            .userId(owner.id())
            .conversationId(readOnly.id())
            .agentId(agent.id())
            .profileName(PROFILE)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .timing(now.minus(Duration.ofMinutes(20)), now.minus(Duration.ofMinutes(10)))
            .build());
        takenAt(now.minus(Duration.ofMinutes(5)));
        UUID card = card("HUMAN_BROWSER", now.minus(Duration.ofMinutes(4)), stopped, readOnly);

        handovers.giveBack(owner.id(), null);

        assertThat(outcomeOf(card)).isEqualTo("DONE");
        assertThat(PendingQueueFixtures.rows(pending, readOnly.id())).isEmpty();
        Instant until = Instant.now().plusSeconds(5);
        while (executions.findAll().stream().noneMatch(run -> readOnly.id().equals(run.conversationId()) && !run.id().equals(stopped.id()))
            && Instant.now().isBefore(until)) {
            Thread.onSpinWait();
        }
        assertThat(executions.findAll()).as("이어 가는 turn 이 그 대화에 열린다")
            .anyMatch(run -> readOnly.id().equals(run.conversationId()) && !run.id().equals(stopped.id()));
    }


    @Test
    @DisplayName("띠의 다 했어요는 보이는 카드 하나만 닫고 그 카드의 글을 서버가 넣으며, 다른 대화의 결제 카드와 가져오기는 그대로 남는다")
    void finishClosesOnlyThatCard() {
        Conversation elsewhere = conversations.save(Conversation.startedForRoom(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(1))));
        UUID other = card("PAYMENT", now.minus(Duration.ofMinutes(3)), origin, elsewhere);
        UUID shown = card("PAYMENT", now.minus(Duration.ofMinutes(2)));
        takenAt(now.minus(Duration.ofMinutes(1)));

        HandoffCloseView view = resumer.finish(user(), shown);

        assertThat(view.result()).isEqualTo(HandoffCloseResult.CONTINUE);
        assertThat(outcomeOf(shown)).isEqualTo("DONE");
        assertThat(outcomeOf(other)).isNull();
        assertThat(sent()).filteredOn(text -> text.contains("결제를 마쳤어요")).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT human_held_at FROM user_browser WHERE id = ?", Timestamp.class, browserId)).isNotNull();
    }


    @Test
    @DisplayName("띠의 다 했어요는 화면에서 열 수 없는 점검 자리 대화의 카드도 대화 번호 없이 마친다")
    void finishClosesCardOfUnopenableConversation() {
        Conversation check = conversations.save(Conversation.startedForCheckRun(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(1))));
        UUID card = card("PAYMENT", now.minus(Duration.ofMinutes(2)), origin, check);

        resumer.finish(user(), card);

        assertThat(outcomeOf(card)).isEqualTo("DONE");
    }


    @Test
    @DisplayName("띠의 다 했어요는 남의 카드와 이미 닫힌 카드를 없는 카드와 같은 응답으로 거절한다")
    void finishRefusesOthersAndClosedCards() {
        UUID card = card("PAYMENT", now.minus(Duration.ofMinutes(2)));
        CurrentUser stranger = new CurrentUser(owner.id() + 100_000, "stranger@example.com", "남", 1L, UserRole.MEMBER);

        assertThatThrownBy(() -> resumer.finish(stranger, card))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        assertThat(outcomeOf(card)).isNull();

        resumer.finish(user(), card);
        assertThatThrownBy(() -> resumer.finish(user(), card))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        assertThatThrownBy(() -> resumer.finish(user(), UUID.randomUUID()))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
    }


    @Test
    @DisplayName("사람이 가져가 멈춘 답을 돌려주면 같은 대화의 이어 가는 답이 도구의 차례 청하기로 맡아 둔 차례를 받고, 다른 대화의 일은 기다린다")
    void resumingAnswerTakesReservedTurn() {
        AgentExecution stopped = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        assertThat(turnRequests.request(stopped).granted()).isTrue();

        handovers.takeOver(owner.id(), conversation.publicId().toString());
        assertThat(turnRequests.request(stopped).reason()).isEqualTo(BrowserTurnReason.TAKEN);
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", stopped.id());
        handovers.giveBack(owner.id(), null);

        Conversation elsewhere = conversations.save(Conversation.startedForRoom(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(1))));
        AgentExecution other = McpCallSigner.running(executions, agents, owner.id(), elsewhere.id(), PROFILE, "fos-" + UUID.randomUUID());
        AgentExecution resumed = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        BrowserTurnAnswer waiting = turnRequests.request(other);
        assertThat(waiting.granted()).as("다른 대화의 일은 맡아 둔 차례 뒤에서 기다린다").isFalse();
        assertThat(waiting.reason()).isEqualTo(BrowserTurnReason.OTHER);
        assertThat(turnRequests.request(resumed).granted()).as("같은 대화의 이어 가는 답이 맡아 둔 차례를 받는다").isTrue();
    }


    @Test
    @DisplayName("대화를 지운 직후 카드가 닫히기 전에 돌려주면 이어 갈 답이 없으므로, 다른 대화의 일이 맡아 둔 차례를 기다리지 않고 바로 받는다")
    void deletedConversationDoesNotHoldTurn() throws Exception {
        AgentExecution stopped = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        assertThat(turnRequests.request(stopped).granted()).isTrue();
        handovers.takeOver(owner.id(), conversation.publicId().toString());
        assertThat(turnRequests.request(stopped).reason()).isEqualTo(BrowserTurnReason.TAKEN);
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", stopped.id());
        jdbc.update("UPDATE conversation SET deleted_at = ? WHERE id = ?", Timestamp.from(now), conversation.id());

        handovers.giveBack(owner.id(), null);
        stoppedWork.onConversationDeleted(new ConversationDeleted(conversation.id()));
        background.awaitIdle(Duration.ofSeconds(20));

        assertThat(sent()).noneMatch(text -> text.contains(GIVEN_BACK));
        assertOtherConversationTakesTurn();
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"지우기의 뒤처리", "돌려주는 도중 지우기의 뒤처리", "STOPPED", "LOGIN_EXPIRED", "INVALID", "UNAVAILABLE", "DEFERRED"})
    @DisplayName("돌려주기보다 먼저 다른 까닭으로 카드가 닫혔으면 이어 갈 답이 없으므로, 기다리던 다른 대화의 일이 바로 차례를 받는다")
    void cardClosedBeforeGiveBackDoesNotHoldTurn(String closed) throws Exception {
        AgentExecution stopped = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        assertThat(turnRequests.request(stopped).granted()).isTrue();
        handovers.takeOver(owner.id(), conversation.publicId().toString());
        assertThat(turnRequests.request(stopped).reason()).isEqualTo(BrowserTurnReason.TAKEN);
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", stopped.id());
        if (closed.endsWith("지우기의 뒤처리")) {
            if (closed.startsWith("돌려주는 도중")) {
                // 돌려주기가 자리를 표시한 뒤 카드를 찾기 전에 뒤처리가 카드를 닫는 순서다
                turnSeats.givingBack(owner.id());
            }
            jdbc.update("UPDATE conversation SET deleted_at = ? WHERE id = ?", Timestamp.from(now), conversation.id());
            stoppedWork.onConversationDeleted(new ConversationDeleted(conversation.id()));
            background.awaitIdle(Duration.ofSeconds(20));
        } else {
            jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = ? WHERE origin_execution_id = ?", Timestamp.from(now), closed, stopped.id());
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM connector_action WHERE origin_execution_id = ? AND handoff_closed_at IS NULL",
            Integer.class, stopped.id())).as("돌려주기 전에 닫혔다").isZero();

        handovers.giveBack(owner.id(), null);

        assertOtherConversationTakesTurn();
    }


    @Test
    @DisplayName("답이 도는 중에 주문서 카드를 그만두면 그 답이 도는 동안은 차례를 지키고, 답이 끝나면 이어 갈 일이 없으므로 다음 구매가 바로 차례를 받는다")
    void stoppedOrderSheetReleasesTurnWhenAnswerEnds() {
        AgentExecution buying = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        assertThat(turnRequests.request(buying).granted()).isTrue();
        var opened = paymentHandoffs.open(owner.id(), buying.id(), "TAB7", PaymentHandoffs.Stage.ORDER_SHEET,
            new PaymentHandoffs.Order("가게", "두유", List.of(), 1, 1000L));
        assertThat(opened.opened()).isTrue();
        assertThat(turnRequests.request(buying).reason()).isEqualTo(BrowserTurnReason.HANDED);
        UUID sheet = handoffs.findOpen(conversation.id(), owner.id()).getFirst().publicId();

        assertThat(buttons.close(user(), conversation.id(), sheet, HandoffCloseOutcome.STOP)).isEqualTo(HandoffCloseResult.STOPPED);

        Conversation elsewhere = conversations.save(Conversation.startedForRoom(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(1))));
        AgentExecution next = McpCallSigner.running(executions, agents, owner.id(), elsewhere.id(), PROFILE, "fos-" + UUID.randomUUID());
        assertThat(turnRequests.request(next).granted()).as("답이 아직 돈다").isFalse();
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", buying.id());
        // 답이 끝나면 대화의 turn 이 닫히며 줄을 다시 본다
        browserTurns.refresh(owner.id());
        assertThat(turnRequests.request(next).granted()).as("답이 끝났다").isTrue();
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"띠", "카드", "카드를 열 때 시작한 판단이 도는 중에 카드"})
    @DisplayName("주문서를 직접 결제하고 다 했어요를 누르면, 화면을 확인하는 동안 기다리던 다른 대화의 일보다 주문 내역 확인이 먼저 차례를 받고 그 뒤에 기다리던 일이 받는다")
    void paymentCheckTakesTurnBeforeOthers(String from) throws Exception {
        List<Runnable> judging = queueJudgements();
        doReturn(PaymentJudgement.of(PaymentJudgement.Screen.UNREADABLE)).when(paymentScreens).judge(any(), any(), any(), any(), any());
        List<Boolean> checked = new ArrayList<>();
        List<AgentExecution> checks = new ArrayList<>();
        doAnswer(call -> {
            AgentExecution check = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
            checks.add(check);
            call.<Consumer<ChatEvent>>getArgument(5).accept(ChatEvent.started(null, check.id(), null));
            checked.add(turnRequests.request(check).granted());
            return null;
        }).when(chat).runContinuation(any(), any(), any(), anyString(), any(), any());
        UUID sheet = finishedAnswerWithSheet();
        AgentExecution other = waitingElsewhere();
        if (from.startsWith("카드를 열 때")) {
            payments.view(owner.id(), conversation.id(), sheet, true);
            assertThat(judging).hasSize(1);
        }

        assertThat(finish(from, sheet)).isEqualTo(HandoffCloseResult.CHECKING);

        browserTurns.refresh(owner.id());
        assertThat(turnRequests.request(other).granted()).as("화면을 확인하는 동안").isFalse();
        assertThat(judging).hasSize(1);
        judging.getFirst().run();
        background.awaitIdle(Duration.ofSeconds(20));
        assertThat(checked).as("내역 확인이 먼저 받는다").containsExactly(true);
        assertThat(turnRequests.request(other).granted()).as("내역을 확인하는 동안").isFalse();
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", checks.getFirst().id());
        browserTurns.refresh(owner.id());
        assertThat(turnRequests.request(other).granted()).as("내역 확인이 끝났다").isTrue();
    }


    @Test
    @DisplayName("결제를 이어 간 답이 다시 넘긴 추가 인증 카드에서 다 했어요를 눌러도, 기다리던 다른 대화의 일보다 주문 내역 확인이 먼저 차례를 받는다")
    void laterPaymentCardTakesTurnBeforeOthers() throws Exception {
        List<Runnable> judging = queueJudgements();
        doReturn(PaymentJudgement.of(PaymentJudgement.Screen.ACTIVE), PaymentJudgement.of(PaymentJudgement.Screen.UNREADABLE))
            .when(paymentScreens).judge(any(), any(), any(), any(), any());
        List<Boolean> granted = new ArrayList<>();
        List<AgentExecution> continued = new ArrayList<>();
        doAnswer(call -> {
            AgentExecution next = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
            continued.add(next);
            call.<Consumer<ChatEvent>>getArgument(5).accept(ChatEvent.started(null, next.id(), null));
            granted.add(turnRequests.request(next).granted());
            if (continued.size() == 1) {
                assertThat(paymentHandoffs.open(owner.id(), next.id(), "TAB7", PaymentHandoffs.Stage.VERIFY, null).opened()).isTrue();
                jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", next.id());
            }
            return null;
        }).when(chat).runContinuation(any(), any(), any(), anyString(), any(), any());
        finish("띠", finishedAnswerWithSheet());
        judging.removeFirst().run();
        background.awaitIdle(Duration.ofSeconds(20));
        assertThat(granted).as("화면 정리를 이어 간 답").containsExactly(true);
        // 이어 간 답이 끝날 때 화면을 다시 보는 판단이다. 카드를 새로 넘겼으므로 아무것도 바꾸지 않는다
        judging.forEach(Runnable::run);
        judging.clear();
        AgentExecution other = waitingElsewhere();

        finish("띠", handoffs.findOpen(conversation.id(), owner.id()).getFirst().publicId());
        assertThat(judging).hasSize(1);
        judging.getFirst().run();
        background.awaitIdle(Duration.ofSeconds(20));

        assertThat(granted).as("내역 확인이 먼저 받는다").containsExactly(true, true);
        assertThat(turnRequests.request(other).granted()).as("내역을 확인하는 동안").isFalse();
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", continued.getLast().id());
        browserTurns.refresh(owner.id());
        assertThat(turnRequests.request(other).granted()).as("내역 확인이 끝났다").isTrue();
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"판단 뒤의 처리가 예외로 끝남", "실행기가 판단을 받지 않음"})
    @DisplayName("결제 화면 확인이 실패해 내역 확인을 보내지 못하면, 기다리던 다른 대화의 일이 바로 차례를 받는다")
    void failedPaymentCheckReleasesTurn(String failure) {
        List<Runnable> judging = queueJudgements();
        doThrow(new IllegalStateException("judge")).when(paymentScreens).judge(any(), any(), any(), any(), any());
        doThrow(new IllegalStateException("continue")).when(continuations).request(any(), any());
        if (failure.startsWith("실행기")) {
            doReturn(false).when(judges).submit(any());
        }
        UUID sheet = finishedAnswerWithSheet();
        AgentExecution other = waitingElsewhere();

        finish("띠", sheet);
        judging.forEach(judge -> assertThatThrownBy(judge::run).isInstanceOf(IllegalStateException.class));

        assertThat(turnRequests.request(other).granted()).isTrue();
    }


    @Test
    @DisplayName("읽기 전용 대화의 멈춘 답을 돌려줬는데 이어 가는 답이 시작하지 못하면, 기다리던 다른 대화의 일이 바로 차례를 받는다")
    void failedReadOnlyContinuationReleasesTurn() throws Exception {
        Conversation readOnly = conversations.save(Conversation.startedBy(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(1))));
        AgentExecution stopped = McpCallSigner.running(executions, agents, owner.id(), readOnly.id(), PROFILE, "fos-" + UUID.randomUUID());
        assertThat(turnRequests.request(stopped).granted()).isTrue();
        handovers.takeOver(owner.id(), readOnly.publicId().toString());
        assertThat(turnRequests.request(stopped).reason()).isEqualTo(BrowserTurnReason.TAKEN);
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", stopped.id());
        doThrow(new IllegalStateException("continue")).when(chat).runContinuation(any(), any(), any(), anyString(), any(), any());

        handovers.giveBack(owner.id(), null);
        background.awaitIdle(Duration.ofSeconds(20));

        verify(chat).runContinuation(any(), any(), any(), anyString(), any(), any());
        assertOtherConversationTakesTurn();
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"띠", "카드"})
    @DisplayName("하위 작업이 띄운 카드에서 다 했어요를 누르고 그 하위 작업이 브라우저를 받아 일을 끝내면, 기다리던 다른 대화의 일이 바로 차례를 받는다")
    void finishedSubtaskReleasesTurn(String from) {
        AgentExecution run = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        DelegatedSubtask subtask = subtasks.saveAndFlush(DelegatedSubtask.waiting(null, 0, "give-back-" + UUID.randomUUID(), owner.id(), conversation.id(),
            origin.id(), null, agent.id(), "이름", "지시", List.of(), "fos-" + UUID.randomUUID(), null, now));
        jdbc.update("UPDATE delegated_subtask SET work_id = id, status = 'RUNNING', current_execution_id = ? WHERE id = ?", run.id(), subtask.id());
        jdbc.update("UPDATE agent_execution SET subtask_id = ? WHERE id = ?", subtask.id(), run.id());
        run = executions.findById(run.id()).orElseThrow();
        assertThat(turnRequests.request(run).granted()).isTrue();
        UUID card = card("CAPTCHA", now, run, conversation);
        AgentExecution other = waitingElsewhere();

        assertThat(finish(from, card)).isEqualTo(HandoffCloseResult.RESUMED);
        browserTurns.refresh(owner.id());
        assertThat(turnRequests.request(other).granted()).as("하위 작업이 아직 이어 받지 않았다").isFalse();
        assertThat(turnRequests.request(run).granted()).as("하위 작업이 이어 받는다").isTrue();
        jdbc.update("UPDATE delegated_subtask SET status = 'SUCCEEDED' WHERE id = ?", subtask.id());
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", run.id());
        browserTurns.refresh(owner.id());

        assertThat(turnRequests.request(other).granted()).as("하위 작업이 끝났다").isTrue();
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"띠", "카드"})
    @DisplayName("멈춘 하위 작업의 카드를 마쳐 다시 실행됐는데 브라우저를 쓰지 않고 돌면, 카드를 마친 때부터 3분 뒤에 다른 대화의 일이 받는다")
    void resumedSubtaskWithoutBrowserReleasesTurn(String from) throws Exception {
        clock.set(now);
        AgentExecution run = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        DelegatedSubtask subtask = subtasks.saveAndFlush(DelegatedSubtask.waiting(null, 0, "give-back-" + UUID.randomUUID(), owner.id(), conversation.id(),
            origin.id(), null, agent.id(), "이름", "지시", List.of(), "fos-" + UUID.randomUUID(), null, now));
        jdbc.update("UPDATE delegated_subtask SET work_id = id, status = 'RUNNING', current_execution_id = ? WHERE id = ?", run.id(), subtask.id());
        jdbc.update("UPDATE agent_execution SET subtask_id = ? WHERE id = ?", subtask.id(), run.id());
        assertThat(turnRequests.request(executions.findById(run.id()).orElseThrow()).granted()).isTrue();
        UUID card = card("CAPTCHA", now, run, conversation);
        // 카드가 뜨면 주인이 바뀐 사건으로 줄을 다시 본다. 쥐던 자리가 맡아 둔 자리로 간다
        browserTurns.refresh(owner.id());
        assertThat(browserTurns.holder(owner.id())).as("사람이 화면을 쓴다").isEmpty();
        AgentExecution other = waitingElsewhere();
        jdbc.update("UPDATE delegated_subtask SET status = 'PAUSED' WHERE id = ?", subtask.id());
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", run.id());

        assertThat(finish(from, card)).isEqualTo(HandoffCloseResult.RESUMED);
        background.awaitIdle(Duration.ofSeconds(20));
        assertThat(subtasks.findById(subtask.id()).orElseThrow().status()).as("멈춘 줄이 다시 실행됐다").isNotEqualTo(SubtaskStatus.PAUSED);
        // 가짜 런타임의 끝과 상관없이 브라우저를 쓰지 않고 도는 구간을 본다
        jdbc.update("UPDATE delegated_subtask SET status = 'RUNNING' WHERE id = ?", subtask.id());
        for (int minute = 0; minute < 2; minute++) {
            clock.advance(Duration.ofMinutes(1));
            browserTurns.refresh(owner.id());
        }
        assertThat(turnRequests.request(other).granted()).as("3분이 지나지 않았다").isFalse();
        clock.advance(Duration.ofMinutes(1));
        browserTurns.refresh(owner.id());

        assertThat(turnRequests.request(other).granted()).as("브라우저를 쓰지 않은 채 3분이 지났다").isTrue();
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"띠", "카드"})
    @DisplayName("답이 도는 중에 확인 카드를 마치고 그 답이 브라우저를 더 쓴 뒤 끝나면, 기다리던 다른 대화의 일이 바로 받고 마침 글로 열린 답은 그 뒤에 받는다")
    void queuedCardAnswerWaitsBehindOthers(String from) throws Exception {
        TurnHandle handle = chatTurns.open(owner.id(), conversation.id());
        AgentExecution asking = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        assertThat(turnRequests.request(asking).granted()).isTrue();
        // 차례를 받은 뒤에 띄운 카드다. 앞 시각이면 다른 일이 화면을 쓴 것으로 보아 서버가 바로 이어 가는 길로 간다
        UUID card = card("CAPTCHA", clock.instant().plusSeconds(1), asking, conversation);
        AgentExecution other = waitingElsewhere();

        assertThat(finish(from, card)).isEqualTo(HandoffCloseResult.CONTINUE);
        if ("카드".equals(from)) {
            // 웹이 CONTINUE 를 받고 대화가 바빠 대기 줄에 넣는 글이다
            pendingMessages.enqueueCard(user(), conversation.id(), HandoffNeed.CAPTCHA.done(), asking.id(), false);
        }
        assertThat(turnRequests.request(asking).granted()).as("돌던 답이 브라우저를 더 쓴다").isTrue();
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", asking.id());
        chatTurns.close(handle);
        assertThat(sent()).filteredOn(text -> text.contains(HandoffNeed.CAPTCHA.done())).hasSize(1);
        background.awaitIdle(Duration.ofSeconds(20));

        AgentExecution resumed = resumedAfter(other);
        browserTurns.refresh(owner.id());
        assertThat(turnRequests.request(other).granted()).as("먼저 기다리던 일이 3분을 기다리지 않고 받는다").isTrue();
        assertThat(turnRequests.request(resumed).granted()).as("마침 글로 열린 답은 그 뒤에 선다").isFalse();
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", other.id());
        browserTurns.refresh(owner.id());
        assertThat(turnRequests.request(resumed).granted()).as("기다리던 일이 끝났다").isTrue();
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"띠", "카드"})
    @DisplayName("서비스 연결 카드와 보안 확인 카드가 함께 열린 답에서 보안 확인만 마치면, 이어 가는 답이 기다리던 다른 대화의 일보다 먼저 자리를 받는다")
    void cardAnswerTakesSeatWhileConnectionCardIsOpen(String from) throws Exception {
        TurnHandle handle = chatTurns.open(owner.id(), conversation.id());
        AgentExecution asking = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        assertThat(turnRequests.request(asking).granted()).isTrue();
        UUID connection = card("CONNECTION", clock.instant().plusSeconds(1), asking, conversation);
        UUID captcha = card("CAPTCHA", clock.instant().plusSeconds(1), asking, conversation);
        // 카드가 뜨면 주인이 바뀐 사건으로 줄을 다시 본다
        browserTurns.refresh(owner.id());
        AgentExecution other = waitingElsewhere();
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", asking.id());

        assertThat(finish(from, captcha)).isEqualTo(HandoffCloseResult.CONTINUE);
        if ("카드".equals(from)) {
            pendingMessages.enqueueCard(user(), conversation.id(), HandoffNeed.CAPTCHA.done(), asking.id(), false);
        }
        chatTurns.close(handle);
        assertThat(sent()).filteredOn(text -> text.contains(HandoffNeed.CAPTCHA.done())).hasSize(1);
        background.awaitIdle(Duration.ofSeconds(20));

        AgentExecution resumed = resumedAfter(other);
        assertThat(outcomeOf(connection)).as("연결 카드는 열려 있다").isNull();
        browserTurns.refresh(owner.id());
        assertThat(turnRequests.request(other).granted()).as("다른 대화의 일").isFalse();
        assertThat(turnRequests.request(resumed).granted()).as("보안 확인으로 이어 가는 답").isTrue();
    }


    /** 마침 글로 열린 답이다. 가짜 런타임은 답을 끝내지 않고 예외를 내므로 그 실행은 도는 채로 남는다. */
    private AgentExecution resumedAfter(AgentExecution other) {
        AgentExecution resumed = executions.findAll().stream()
            .filter(run -> conversation.id().equals(run.conversationId()) && run.id() > other.id())
            .findFirst()
            .orElseThrow();
        assertThat(resumed.status()).isEqualTo(ExecutionStatus.RUNNING);
        return resumed;
    }


    /** 결제 화면 판단을 바로 돌리지 않고 모은다. */
    private List<Runnable> queueJudgements() {
        List<Runnable> judging = new ArrayList<>();
        doAnswer(call -> judging.add(call.getArgument(0))).when(judges).submit(any());
        return judging;
    }


    /** 주문서를 사람에게 넘기고 끝난 답이다. 그 일의 브라우저 자리는 카드가 닫힐 때까지 맡아 둔다. */
    private UUID finishedAnswerWithSheet() {
        AgentExecution buying = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        assertThat(turnRequests.request(buying).granted()).isTrue();
        assertThat(paymentHandoffs.open(owner.id(), buying.id(), "TAB7", PaymentHandoffs.Stage.ORDER_SHEET,
            new PaymentHandoffs.Order("가게", "두유", List.of(), 1, 1000L)).opened()).isTrue();
        assertThat(turnRequests.request(buying).reason()).isEqualTo(BrowserTurnReason.HANDED);
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", buying.id());
        return handoffs.findOpen(conversation.id(), owner.id()).getFirst().publicId();
    }


    /** 다른 대화에서 브라우저 차례를 기다리는 일이다. */
    private AgentExecution waitingElsewhere() {
        Conversation elsewhere = conversations.save(Conversation.startedForRoom(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(1))));
        AgentExecution other = McpCallSigner.running(executions, agents, owner.id(), elsewhere.id(), PROFILE, "fos-" + UUID.randomUUID());
        assertThat(turnRequests.request(other).granted()).isFalse();
        return other;
    }


    private HandoffCloseResult finish(String from, UUID sheet) {
        return "띠".equals(from) ? resumer.finish(user(), sheet).result()
            : buttons.close(user(), conversation.id(), sheet, HandoffCloseOutcome.DONE);
    }


    private void assertOtherConversationTakesTurn() {
        Conversation elsewhere = conversations.save(Conversation.startedForRoom(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(1))));
        AgentExecution other = McpCallSigner.running(executions, agents, owner.id(), elsewhere.id(), PROFILE, "fos-" + UUID.randomUUID());
        BrowserTurnAnswer answer = turnRequests.request(other);
        assertThat(answer.granted()).as("거절 까닭 %s", answer.reason()).isTrue();
    }


    @Test
    @DisplayName("오래된 로그인 카드가 열린 채 화면을 만지고 로그인하지 않은 채 돌려주면, 카드는 열어 두고 멈춘 답이 기다리지 않고 바로 차례를 받는다")
    void openLoginCardDoesNotBlockGivenBackAnswer() {
        clock.set(now);
        AgentExecution stopped = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        assertThat(turnRequests.request(stopped).granted()).isTrue();
        // 카드를 띄운 일의 차례를 같은 대화가 이어받으면 화면의 기준 시각이 카드보다 앞이라 그 카드를 계속 센다
        jdbc.update("UPDATE user_browser SET screen_passed_at = ? WHERE id = ?", Timestamp.from(now.minus(Duration.ofMinutes(30))), browserId);
        UUID login = openLogin(conversation);
        assertThat(turnRequests.request(stopped).granted()).as("오래된 카드는 사람 차지가 아니다").isTrue();

        handovers.takeOver(owner.id(), conversation.publicId().toString());
        assertThat(turnRequests.request(stopped).reason()).isEqualTo(BrowserTurnReason.TAKEN);
        owners.humanInput(owner.id());
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", stopped.id());
        handovers.giveBack(owner.id(), null);

        assertThat(outcomeOf(login)).as("로그인 카드는 열어 둔다").isNull();
        assertThat(owners.refreshed(owner.id())).isNotEqualTo(BrowserOwner.HUMAN);
        AgentExecution resumed = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        assertThat(turnRequests.request(resumed).granted()).isTrue();
        expiry.scheduledSweep();
        assertThat(outcomeOf(login)).as("돌려줬다고 바로 만료되지 않는다").isNull();
        clock.advance(Duration.ofMinutes(11));
        expiry.scheduledSweep();
        assertThat(outcomeOf(login)).as("마지막 입력에서 10분이 지나면 만료된다").isNotNull();
    }


    @Test
    @DisplayName("다른 대화의 일이 쓰던 화면을 가져가 만지고 돌려줘도, 띄운 지 10분이 지난 로그인 카드는 마지막 입력에서 10분까지 열려 있다")
    void openLoginCardSurvivesGiveBackOfOtherWork() {
        clock.set(now);
        UUID login = openLogin(conversation);
        Conversation elsewhere = conversations.save(Conversation.startedForRoom(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(1))));
        AgentExecution working = McpCallSigner.running(executions, agents, owner.id(), elsewhere.id(), PROFILE, "fos-" + UUID.randomUUID());
        assertThat(turnRequests.request(working).granted()).isTrue();
        // 화면이 로그인 카드를 띄운 일에서 다른 대화의 일로 넘어가, 그 카드는 이 화면의 사람 차지로 세지 않는다
        jdbc.update("UPDATE user_browser SET screen_passed_at = ? WHERE id = ?", Timestamp.from(now.minus(Duration.ofMinutes(5))), browserId);

        handovers.takeOver(owner.id(), elsewhere.publicId().toString());
        owners.humanInput(owner.id());
        clock.advance(Duration.ofMinutes(1));
        handovers.giveBack(owner.id(), null);

        assertThat(owners.refreshed(owner.id())).isNotEqualTo(BrowserOwner.HUMAN);
        expiry.scheduledSweep();
        assertThat(outcomeOf(login)).as("방금 만졌으면 닫지 않는다").isNull();
        clock.advance(Duration.ofMinutes(10));
        expiry.scheduledSweep();
        assertThat(outcomeOf(login)).as("마지막 입력에서 10분이 지나면 만료된다").isNotNull();
    }


    /** 띄운 지 10분이 지났고 비서가 보던 화면이 남은 로그인 카드다. 값 칸을 보이지 않아 화면으로 마침을 확인해야 하고, 확인하지 못해 열린 채 남는다. */
    private UUID openLogin(Conversation where) {
        AgentExecution run = executions.save(AgentExecution.builder()
            .userId(owner.id())
            .conversationId(where.id())
            .agentId(agent.id())
            .profileName(PROFILE)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .timing(now.minus(Duration.ofMinutes(20)), now.minus(Duration.ofMinutes(12)))
            .build());
        UUID login = card("LOGIN", now.minus(Duration.ofMinutes(12)), run, where);
        jdbc.update("UPDATE connector_action SET handoff_tab = 'TAB1' WHERE public_id = ?", (Object)bytes(login));
        doReturn(false).when(leftTabs).gone(any(), anyString(), any());
        doReturn(Optional.empty()).when(loginScreens).digest(any(), anyString());
        return login;
    }


    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM notification WHERE user_id IN (SELECT id FROM app_user WHERE email = 'give-back@example.com')");
        // 결제와 로그인 카드도 지운다. 남기면 같은 탭 이름으로 카드를 찾는 다른 테스트가 집어 간다
        jdbc.update("DELETE FROM connector_action WHERE user_id IN (SELECT id FROM app_user WHERE email = 'give-back@example.com')");
        jdbc.update("DELETE FROM user_browser WHERE user_id IN (SELECT id FROM app_user WHERE email = 'give-back@example.com')");
        jdbc.update("DELETE FROM delegated_subtask WHERE user_id IN (SELECT id FROM app_user WHERE email = 'give-back@example.com')");
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        jdbc.update("DELETE FROM chat_message WHERE conversation_id IN (SELECT id FROM conversation WHERE title = ?)", TITLE);
        jdbc.update("DELETE FROM conversation WHERE title = ?", TITLE);
        jdbc.update("DELETE FROM app_user WHERE email = 'give-back@example.com'");
    }


    /** 서버가 이 대화에 넣은 글이다. 대기 줄의 글이 다음 turn 으로 나가 사람 메시지로 저장되기를 잠시 기다린 뒤, 남은 대기 글과 사람 메시지를 모은다. */
    private List<String> sent() {
        Instant until = Instant.now().plusSeconds(5);
        while (!PendingQueueFixtures.rows(pending, conversation.id()).isEmpty() && Instant.now().isBefore(until)) {
            Thread.onSpinWait();
        }
        List<String> texts = new ArrayList<>();
        PendingQueueFixtures.rows(pending, conversation.id()).forEach(row -> texts.add(row.content()));
        messages.findByConversationIdOrderByIdAsc(conversation.id()).stream()
            .filter(message -> message.role() == MessageRole.USER)
            .map(ChatMessage::content)
            .forEach(texts::add);
        return texts.stream().flatMap(text -> Stream.ofNullable(text)).toList();
    }


    private void takenAt(Instant at) {
        jdbc.update("UPDATE user_browser SET human_held_at = ? WHERE id = ?", Timestamp.from(at), browserId);
    }


    private UUID card(String need, Instant at) {
        return card(need, at, origin, conversation);
    }


    private int notices() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE user_id = ? AND kind = 'HANDOFF_REQUESTED'", Integer.class, owner.id());
    }


    private UUID card(String need, Instant at, AgentExecution run, Conversation where) {
        UUID publicId = UUID.randomUUID();
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision,"
                + " passed, status, origin_execution_id, conversation_id, dedupe_key, args_sha256, created_at, handoff_need, handoff_at)"
                + " VALUES (?, ?, ?, 'fos-assistant', 'browser_taken', 'fos_browser_taken', 'READ', 'ALLOWED', TRUE, 'SUCCEEDED', ?, ?, ?,"
                + " ?, ?, ?, ?)",
            bytes(publicId), owner.id(), agent.id(), run.id(), where.id(), UUID.randomUUID().toString(), "0".repeat(64),
            Timestamp.from(at), need, Timestamp.from(at));
        return publicId;
    }


    private String outcomeOf(UUID card) {
        return jdbc.queryForObject("SELECT handoff_outcome FROM connector_action WHERE public_id = ?", String.class, bytes(card));
    }


    private CurrentUser user() {
        return new CurrentUser(owner.id(), owner.email(), "주인", 1L, UserRole.MEMBER);
    }


    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}
