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
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.connector.payment.application.PaymentContinuations;
import com.bifos.assistant.connector.payment.application.PaymentFlows;
import com.bifos.assistant.connector.payment.application.PaymentJudgeExecutor;
import com.bifos.assistant.connector.payment.application.PaymentScreens;
import com.bifos.assistant.connector.payment.application.dto.PaymentJudgement;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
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
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 카드를 마친 뒤 브라우저 차례를 누가 받는지 실제 DB 로 본다. 규칙은 {@code docs/features/browser/browser-lock/design.md} 의 「카드를 닫기 전의 표시」 다. 이어 갈 답이 있으면 기다리던
 * 일보다 먼저 받고, 없으면 기다리던 일이 바로 받는다.
 */
@BackendIntegrationTest
class CardDoneTurnOrderTest {

    private static final String PROFILE = "card-done-turn-test";
    private static final String TITLE = "카드 마침 차례 대화";

    @Autowired
    HandoffButtons buttons;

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
    JdbcTemplate jdbc;

    @Autowired
    BrowserTurnRequests turnRequests;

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
    DelegatedSubtaskRepository subtasks;

    private AppUser owner;
    private Agent agent;
    private Conversation conversation;
    private AgentExecution origin;
    private Instant now;


    @BeforeEach
    void setUp() {
        cleanup();
        now = Instant.now();
        owner = users.save(AppUser.of("card-done-turn@example.com", "주인", 1L, UserRole.MEMBER));
        agent = McpCallSigner.agentFor(agents, PROFILE, owner.id());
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
    @ValueSource(strings = {"카드", "카드를 열 때 시작한 판단이 도는 중에 카드"})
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

        assertThat(finish(sheet)).isEqualTo(HandoffCloseResult.CHECKING);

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
        finish(finishedAnswerWithSheet());
        judging.removeFirst().run();
        background.awaitIdle(Duration.ofSeconds(20));
        assertThat(granted).as("화면 정리를 이어 간 답").containsExactly(true);
        // 이어 간 답이 끝날 때 화면을 다시 보는 판단이다. 카드를 새로 넘겼으므로 아무것도 바꾸지 않는다
        judging.forEach(Runnable::run);
        judging.clear();
        AgentExecution other = waitingElsewhere();

        finish(handoffs.findOpen(conversation.id(), owner.id()).getFirst().publicId());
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

        finish(sheet);
        judging.forEach(judge -> assertThatThrownBy(judge::run).isInstanceOf(IllegalStateException.class));

        assertThat(turnRequests.request(other).granted()).isTrue();
    }


    @ParameterizedTest(name = "{0} 카드, {1}")
    @CsvSource({"CAPTCHA, 그만둠", "LOGIN, 10분 지남"})
    @DisplayName("카드를 마쳤는데 이어 가는 답이 시작하지 못하면 카드가 다시 열려 다른 대화의 일이 계속 기다리고, 카드를 그만두면 기다리던 일이, 로그인 카드의 10분이 지나면 새로 온 일이 받는다")
    void reopenedCardKeepsOthersWaitingUntilItEnds(String need, String end) throws Exception {
        Conversation readOnly = conversations.save(Conversation.startedBy(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(1))));
        AgentExecution stopped = McpCallSigner.running(executions, agents, owner.id(), readOnly.id(), PROFILE, "fos-" + UUID.randomUUID());
        assertThat(turnRequests.request(stopped).granted()).isTrue();
        UUID card = card(need, clock.instant().plusSeconds(1), stopped, readOnly);
        browserTurns.refresh(owner.id());
        AgentExecution other = waitingElsewhere();
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", stopped.id());
        doThrow(new IllegalStateException("continue")).when(chat).runContinuation(any(), any(), any(), anyString(), any(), any());

        buttons.close(user(), readOnly.id(), card, HandoffCloseOutcome.DONE);
        background.awaitIdle(Duration.ofSeconds(20));

        verify(chat).runContinuation(any(), any(), any(), anyString(), any(), any());
        assertThat(outcomeOf(card)).as("카드가 다시 열렸다").isNull();
        browserTurns.refresh(owner.id());
        assertThat(turnRequests.request(other).granted()).as("다시 열린 카드가 있다").isFalse();

        if (end.equals("그만둠")) {
            buttons.close(user(), readOnly.id(), card, HandoffCloseOutcome.STOP);
            background.awaitIdle(Duration.ofSeconds(20));
        } else {
            clock.advance(Duration.ofMinutes(11));
            // 기다리던 일은 그사이 기다림 한도를 넘겨 포기했다. 새로 온 일이 받는지 본다
            jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", other.id());
            other = McpCallSigner.running(executions, agents, owner.id(), other.conversationId(), PROFILE, "fos-" + UUID.randomUUID());
        }
        browserTurns.refresh(owner.id());
        assertThat(turnRequests.request(other).granted()).as(end).isTrue();
    }


    @Test
    @DisplayName("하위 작업이 띄운 카드에서 다 했어요를 누르고 그 하위 작업이 브라우저를 받아 일을 끝내면, 기다리던 다른 대화의 일이 바로 차례를 받는다")
    void finishedSubtaskReleasesTurn() {
        AgentExecution run = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        DelegatedSubtask subtask = subtasks.saveAndFlush(DelegatedSubtask.waiting(null, 0, "card-done-" + UUID.randomUUID(), owner.id(), conversation.id(),
            origin.id(), null, agent.id(), "이름", "지시", List.of(), "fos-" + UUID.randomUUID(), null, now));
        jdbc.update("UPDATE delegated_subtask SET work_id = id, status = 'RUNNING', current_execution_id = ? WHERE id = ?", run.id(), subtask.id());
        jdbc.update("UPDATE agent_execution SET subtask_id = ? WHERE id = ?", subtask.id(), run.id());
        run = executions.findById(run.id()).orElseThrow();
        assertThat(turnRequests.request(run).granted()).isTrue();
        UUID card = card("CAPTCHA", now, run, conversation);
        AgentExecution other = waitingElsewhere();

        assertThat(finish(card)).isEqualTo(HandoffCloseResult.RESUMED);
        browserTurns.refresh(owner.id());
        assertThat(turnRequests.request(other).granted()).as("하위 작업이 아직 이어 받지 않았다").isFalse();
        assertThat(turnRequests.request(run).granted()).as("하위 작업이 이어 받는다").isTrue();
        jdbc.update("UPDATE delegated_subtask SET status = 'SUCCEEDED' WHERE id = ?", subtask.id());
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", run.id());
        browserTurns.refresh(owner.id());

        assertThat(turnRequests.request(other).granted()).as("하위 작업이 끝났다").isTrue();
    }


    @Test
    @DisplayName("멈춘 하위 작업의 카드를 마쳐 다시 실행됐는데 브라우저를 쓰지 않고 돌면, 카드를 마친 때부터 3분 뒤에 다른 대화의 일이 받는다")
    void resumedSubtaskWithoutBrowserReleasesTurn() throws Exception {
        clock.set(now);
        AgentExecution run = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        DelegatedSubtask subtask = subtasks.saveAndFlush(DelegatedSubtask.waiting(null, 0, "card-done-" + UUID.randomUUID(), owner.id(), conversation.id(),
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

        assertThat(finish(card)).isEqualTo(HandoffCloseResult.RESUMED);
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


    @Test
    @DisplayName("답이 도는 중에 확인 카드를 마치고 그 답이 브라우저를 더 쓴 뒤 끝나도, 서버가 이어 간 답이 기다리던 다른 대화의 일보다 먼저 받는다")
    void deferredCardAnswerKeepsSeat() throws Exception {
        TurnHandle handle = chatTurns.open(owner.id(), conversation.id());
        AgentExecution asking = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        assertThat(turnRequests.request(asking).granted()).isTrue();
        // 차례를 받은 뒤에 띄운 카드다. 앞 시각이면 다른 일이 화면을 쓴 것으로 보아 서버가 바로 이어 가는 길로 간다
        UUID card = card("CAPTCHA", clock.instant().plusSeconds(1), asking, conversation);
        AgentExecution other = waitingElsewhere();

        assertThat(finish(card)).isEqualTo(HandoffCloseResult.RESUMED);
        assertThat(turnRequests.request(asking).granted()).as("돌던 답이 브라우저를 더 쓴다").isTrue();
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", asking.id());
        chatTurns.close(handle);
        background.awaitIdle(Duration.ofSeconds(20));

        AgentExecution resumed = resumedAfter(other);
        browserTurns.refresh(owner.id());
        assertThat(turnRequests.request(other).granted()).as("다른 대화의 일").isFalse();
        assertThat(turnRequests.request(resumed).granted()).as("이어 가는 답").isTrue();
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", resumed.id());
        browserTurns.refresh(owner.id());
        assertThat(turnRequests.request(other).granted()).as("이어 가는 답이 끝났다").isTrue();
    }


    @Test
    @DisplayName("보안 확인 카드를 둔 채 같은 대화에 보낸 글의 답이 그 카드를 기다릴 때 다 했어요를 누르면, 그 답이 바로 브라우저를 받고 끝난 뒤 카드의 일을 이어 간다")
    void pressedCardLetsWaitingAnswerOfSameConversationRun() throws Exception {
        AgentExecution asking = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        assertThat(turnRequests.request(asking).granted()).isTrue();
        UUID card = card("CAPTCHA", clock.instant().plusSeconds(1), asking, conversation);
        browserTurns.refresh(owner.id());
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", asking.id());
        TurnHandle handle = chatTurns.open(owner.id(), conversation.id());
        AgentExecution next = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        assertThat(turnRequests.request(next).granted()).as("새 답은 열린 카드를 기다린다").isFalse();
        browserTurns.refresh(owner.id());

        assertThat(finish(card)).isEqualTo(HandoffCloseResult.RESUMED);
        assertThat(outcomeOf(card)).as("새 답이 도는 동안 카드는 닫지 않는다").isNull();
        browserTurns.refresh(owner.id());
        assertThat(turnRequests.request(next).granted()).as("마침을 누른 카드는 새 답을 막지 않는다").isTrue();

        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", next.id());
        chatTurns.close(handle);
        background.awaitIdle(Duration.ofSeconds(20));
        assertThat(outcomeOf(card)).isEqualTo("DONE");
        resumedAfter(next);
    }


    @ParameterizedTest(name = "새 답이 {0}")
    @ValueSource(strings = {"브라우저를 씀", "브라우저를 쓰지 않고 4분을 넘김", "브라우저를 쓰며 4분을 넘김", "브라우저를 쓰다 사람이 가져갔다 돌려줌"})
    @DisplayName("보안 확인 카드를 둔 채 같은 대화에 보낸 글의 답이 도는 중에 다 했어요를 누르면, 그 답이 끝난 뒤 기다리던 다른 대화의 일보다 카드를 이어 가는 답이 먼저 받는다")
    void continuationKeepsOrderAfterAnswerOfSameConversation(String next) throws Exception {
        AgentExecution asking = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        assertThat(turnRequests.request(asking).granted()).isTrue();
        UUID card = card("CAPTCHA", clock.instant().plusSeconds(1), asking, conversation);
        browserTurns.refresh(owner.id());
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", asking.id());
        TurnHandle handle = chatTurns.open(owner.id(), conversation.id());
        AgentExecution answer = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        AgentExecution other = waitingElsewhere();
        assertThat(finish(card)).isEqualTo(HandoffCloseResult.RESUMED);
        browserTurns.refresh(owner.id());

        boolean uses = !next.startsWith("브라우저를 쓰지");
        if (uses) {
            assertThat(turnRequests.request(answer).granted()).as("같은 대화의 새 답").isTrue();
        }
        if (next.endsWith("돌려줌")) {
            // 카드를 띄운 일은 사람이 마치면 먼저 이어 간다. 순서를 보려는 두 일이 띄운 것이 아니게, 이미 끝난 다른 대화의 카드로 둔다
            Conversation third = conversations.save(Conversation.startedForRoom(owner.id(), TITLE, agent.id(), now.minus(Duration.ofHours(1))));
            AgentExecution ended = McpCallSigner.running(executions, agents, owner.id(), third.id(), PROFILE, "fos-" + UUID.randomUUID());
            jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", ended.id());
            UUID taken = card("CAPTCHA", clock.instant().plusSeconds(1), ended, third);
            browserTurns.refresh(owner.id());
            assertThat(turnRequests.request(answer).granted()).as("사람이 쓰는 동안").isFalse();
            jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = 'STOPPED' WHERE public_id = ?", Timestamp.from(clock.instant()), bytes(taken));
            browserTurns.refresh(owner.id());
            assertThat(turnRequests.request(answer).granted()).as("돌려받은 새 답").isTrue();
        }
        for (int minute = 0; next.contains("4분") && minute < 4; minute++) {
            clock.advance(Duration.ofMinutes(1));
            if (uses) {
                assertThat(turnRequests.request(answer).granted()).as("새 답이 계속 쓴다").isTrue();
            }
            browserTurns.refresh(owner.id());
        }
        assertThat(turnRequests.request(other).granted()).as("새 답이 도는 동안 다른 대화의 일").isFalse();
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", answer.id());
        chatTurns.close(handle);
        background.awaitIdle(Duration.ofSeconds(20));

        AgentExecution resumed = resumedAfter(other);
        browserTurns.refresh(owner.id());
        assertThat(turnRequests.request(other).granted()).as("이어 가는 답보다 먼저인가").isFalse();
        assertThat(turnRequests.request(resumed).granted()).as("카드를 이어 가는 답").isTrue();
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", resumed.id());
        browserTurns.refresh(owner.id());
        assertThat(turnRequests.request(other).granted()).as("이어 가는 답이 끝났다").isTrue();
    }


    @Test
    @DisplayName("서비스 연결 카드와 보안 확인 카드가 함께 열린 답에서 보안 확인만 마치면, 이어 가는 답이 기다리던 다른 대화의 일보다 먼저 자리를 받는다")
    void cardAnswerTakesSeatWhileConnectionCardIsOpen() throws Exception {
        TurnHandle handle = chatTurns.open(owner.id(), conversation.id());
        AgentExecution asking = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, "fos-" + UUID.randomUUID());
        assertThat(turnRequests.request(asking).granted()).isTrue();
        UUID connection = card("CONNECTION", clock.instant().plusSeconds(1), asking, conversation);
        UUID captcha = card("CAPTCHA", clock.instant().plusSeconds(1), asking, conversation);
        // 카드가 뜨면 주인이 바뀐 사건으로 줄을 다시 본다
        browserTurns.refresh(owner.id());
        AgentExecution other = waitingElsewhere();
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", asking.id());

        assertThat(finish(captcha)).isEqualTo(HandoffCloseResult.RESUMED);
        chatTurns.close(handle);
        background.awaitIdle(Duration.ofSeconds(20));

        AgentExecution resumed = resumedAfter(other);
        assertThat(outcomeOf(connection)).as("연결 카드는 열려 있다").isNull();
        browserTurns.refresh(owner.id());
        assertThat(turnRequests.request(other).granted()).as("다른 대화의 일").isFalse();
        assertThat(turnRequests.request(resumed).granted()).as("보안 확인으로 이어 가는 답").isTrue();
    }


    /** 서버가 이어 간 답이다. 가짜 런타임은 답을 끝내지 않고 예외를 내므로 그 실행은 도는 채로 남는다. */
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


    private HandoffCloseResult finish(UUID card) {
        return buttons.close(user(), conversation.id(), card, HandoffCloseOutcome.DONE);
    }


    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM notification WHERE user_id IN (SELECT id FROM app_user WHERE email = 'card-done-turn@example.com')");
        // 결제와 로그인 카드도 지운다. 남기면 같은 탭 이름으로 카드를 찾는 다른 테스트가 집어 간다
        jdbc.update("DELETE FROM connector_action WHERE user_id IN (SELECT id FROM app_user WHERE email = 'card-done-turn@example.com')");
        jdbc.update("DELETE FROM user_browser WHERE user_id IN (SELECT id FROM app_user WHERE email = 'card-done-turn@example.com')");
        jdbc.update("DELETE FROM delegated_subtask WHERE user_id IN (SELECT id FROM app_user WHERE email = 'card-done-turn@example.com')");
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        jdbc.update("DELETE FROM chat_message WHERE conversation_id IN (SELECT id FROM conversation WHERE title = ?)", TITLE);
        jdbc.update("DELETE FROM conversation WHERE title = ?", TITLE);
        jdbc.update("DELETE FROM app_user WHERE email = 'card-done-turn@example.com'");
    }


    private UUID card(String need, Instant at, AgentExecution run, Conversation where) {
        UUID publicId = UUID.randomUUID();
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision,"
                + " passed, status, origin_execution_id, conversation_id, dedupe_key, args_sha256, created_at, handoff_need, handoff_at)"
                + " VALUES (?, ?, ?, 'fos-assistant', 'browser_page_act', 'fos_browser_page_act', 'READ', 'ALLOWED', TRUE, 'SUCCEEDED', ?, ?, ?,"
                + " ?, ?, ?, ?)",
            bytes(publicId), owner.id(), agent.id(), run.id(), where.id(), UUID.randomUUID().toString(), "0".repeat(64),
            Timestamp.from(at), need, Timestamp.from(at));
        return publicId;
    }


    private CurrentUser user() {
        return new CurrentUser(owner.id(), owner.email(), "주인", 1L, UserRole.MEMBER);
    }


    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }


    private String outcomeOf(UUID card) {
        return jdbc.queryForObject("SELECT handoff_outcome FROM connector_action WHERE public_id = ?", String.class, bytes(card));
    }
}
