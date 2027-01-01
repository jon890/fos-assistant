package com.bifos.assistant.connector.handoff;

import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import java.util.concurrent.Callable;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.connector.handoff.application.dto.LoginReopen;
import com.bifos.assistant.connector.handoff.application.LoginReopens;
import com.bifos.assistant.connector.workloop.application.LoginCardReopens;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardProgress;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.lock.application.BrowserTurnSeats;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryRecorder;
import com.bifos.assistant.chat.delivery.application.dto.DeliveryAttemptRef;
import com.bifos.assistant.chat.delivery.application.dto.DeliveryItemRef;
import com.bifos.assistant.chat.delivery.domain.type.DeliveryAttemptStatus;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.handoff.application.HandoffLoginTurns;
import com.bifos.assistant.connector.handoff.application.ConnectorSubtaskWaits;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineView;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskReportView;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardsView;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.application.Subtasks;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import com.bifos.assistant.connector.handoff.application.dto.SiteChangeTarget;
import com.bifos.assistant.connector.workloop.application.WorkLoopLoginWaits;
import com.bifos.assistant.connector.workloop.application.LoginCardExpirySweep;
import com.bifos.assistant.connector.workloop.application.SiteChanges;
import com.bifos.assistant.connector.workloop.application.WorkLoopLoginRequests;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.login.application.ReloginGate;
import com.bifos.assistant.browser.login.application.port.LoginCardBlocks;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.mcp.application.port.ServiceConnectRequests;
import com.bifos.assistant.connector.action.application.ServiceConnectFixture;
import com.bifos.assistant.testsupport.ThreadSqlCounter;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 카드 응답이 일 하나를 카드 하나로 내고 줄 상태로 카드 상태를 계산하는지 본다(multi-task-card 스펙 REQ2, REQ5, 설계 「카드 응답」).
 * 하위 작업 줄과 실행 줄, 판정 줄은 각 경로가 남기는 모양으로 직접 넣는다.
 */
@BackendIntegrationTest
class WorkTaskCardsTest {

    private static final String PROFILE = "work-cards-test";
    private static final String TITLE = "일 카드 대화";
    private static final Instant NOW = Instant.parse("2026-12-04T00:00:00Z");
    private static final String APPLIED_REPORT = """
        {"kind":"ledger","summary":"가계부를 정리했어요","fields":[
          {"name":"금액","before":"10,000원","after":"12,800원","state":"applied","sensitive":false},
          {"name":"이메일","state":"applied","sensitive":true}],
         "view":{"label":"가계부","url":"https://example.com/ledger"}}
        """;
    private static final String WAITING_REPORT = """
        {"summary":"주문을 기다려요","fields":[{"name":"주문","state":"waiting","waitLabel":"결제 대기","sensitive":false}]}
        """;

    @Autowired
    DelegatedTaskCards tasks;

    @Autowired
    SubtaskScheduler scheduler;

    @Autowired
    DelegatedSubtaskRepository subtasks;

    @Autowired
    ResultDeliveryRecorder deliveries;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock clock;

    @Autowired
    BrowserTurns browserTurns;

    @Autowired
    BrowserTurnSeats browserSeats;

    @Autowired
    Subtasks transitions;

    private AppUser owner;
    private Agent agent;
    private Conversation conversation;
    private AgentExecution answer;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        owner = users.save(AppUser.of("work-cards@example.com", "주인", 1L, UserRole.MEMBER));
        agent = McpCallSigner.agentFor(agents, PROFILE, owner.id());
        conversation = conversations.save(Conversation.startedBy(owner.id(), TITLE, agent.id(), NOW));
        answer = execution(null, null, NOW.minusSeconds(5), NOW.minusSeconds(1), ExecutionStatus.SUCCEEDED);
    }


    @Autowired
    LoginCardExpirySweep sweep;

    @Autowired
    ConnectorHandoffRepository loginCards;

    @Autowired
    WorkLoopLoginRequests loginRequests;

    @Autowired
    BrowserLoginRequests browserLogin;

    @Autowired
    SiteChanges siteChanges;

    @Autowired
    UserBrowserRepository browsers;

    @Autowired
    ReloginGate gate;

    @Autowired
    HandoffLoginTurns loginTurns;

    @Autowired
    TrackingBackgroundTasks backgroundTasks;


    /** 실제 저장소에 브라우저 회차와 쓰기 가능한 대화를 준비한다. */
    private void prepareLoginLoop() {
        conversation = conversations.save(Conversation.startedForRoom(owner.id(), TITLE, agent.id(), NOW));
        answer = execution(null, null, NOW.minusSeconds(5), NOW.minusSeconds(1), ExecutionStatus.SUCCEEDED);
        var browser = UserBrowser.create(owner.id(), UUID.randomUUID().toString(), NOW);
        browser.beginStart(NOW);
        browser.markRunning(new BrowserRef("test-browser"), NOW);
        browsers.saveAndFlush(browser);
    }


    /** 메모리에 로그인 정보가 없는 재기동 직후처럼 저장한 카드와 실행만 남긴다. */
    private UUID loginCard(DelegatedSubtask row) {
        return loginCard(row, answer);
    }


    private UUID loginCard(DelegatedSubtask row, AgentExecution parent) {
        var run = execution(parent, row, NOW, NOW.plusSeconds(1), ExecutionStatus.SUCCEEDED);
        if (row != null) {
            jdbc.update("UPDATE delegated_subtask SET status = 'PAUSED', current_execution_id = ? WHERE id = ?", run.id(), row.id());
        }
        UUID id = action(run, null, "LOGIN", null, null);
        jdbc.update("UPDATE connector_action SET connector_id = ?, tool_name = ?, hermes_tool = ?, handoff_tab = 'OLD', args_json = ?"
            + " WHERE origin_execution_id = ?", ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_LOGIN,
            ControlPlaneActions.hermesTool(ControlPlaneActions.BROWSER_LOGIN), new ServiceConnectArgs("example.org").json(), run.id());
        return id;
    }


    @Autowired
    BrowserHumanCharge humanCharge;


    @Test
    @DisplayName("원격 화면에서 로그인하는 동안 카드가 열린 지 10분이 지나도 최근 입력이 있으면 완료 요청을 받는다")
    void recentRemoteInputKeepsCardActive() {
        prepareLoginLoop();
        var id = loginCard(null);
        clock.advance(Duration.ofMinutes(9));
        humanCharge.humanInput(new BrowserSeat(owner.id(), 1));
        clock.advance(Duration.ofMinutes(2));
        sweep.scheduledSweep();
        assertThat(loginTurns.touched(loginCards.findByPublicId(id).orElseThrow())).isTrue();
        assertThat(loginCards.findByPublicId(id).orElseThrow().loginActivityAt()).isEqualTo(clock.instant());
        clock.advance(Duration.ofMinutes(10));
        assertThat(loginTurns.touched(loginCards.findByPublicId(id).orElseThrow())).isFalse();
    }


    @Test
    @DisplayName("두 요청이 같은 시점의 로그인 카드를 읽었으면 나중 요청은 최신 활동 시각을 읽어 다시 갱신한다")
    void retriesStaleTouch() {
        prepareLoginLoop();
        var id = loginCard(null);
        var original = loginCards.findByPublicId(id).orElseThrow();
        clock.advance(Duration.ofSeconds(1));
        assertThat(loginTurns.touched(original)).isTrue();
        clock.advance(Duration.ofSeconds(1));
        assertThat(loginTurns.touched(original)).isTrue();
        assertThat(loginCards.findByPublicId(id).orElseThrow().loginActivityAt()).isEqualTo(clock.instant());
    }


    @Test
    @DisplayName("주기 점검은 실제 로그인 카드와 그 줄을 한 번만 만료시키고 결과에 의존한 뒤 작업을 못 함으로 끝낸다")
    void sweepExpiresLoginAndDependent() {
        prepareLoginLoop();
        var rows = work(2, List.of(List.of(), List.of(0)));
        var card = loginCard(rows.getFirst());
        clock.advance(Duration.ofSeconds(599));
        sweep.scheduledSweep();
        assertThat(loginCards.findByPublicId(card).orElseThrow().handoff().closedAt()).isNull();
        clock.advance(Duration.ofSeconds(1));
        sweep.scheduledSweep();
        sweep.scheduledSweep();
        assertThat(loginCards.findByPublicId(card).orElseThrow().handoff().outcome()).isEqualTo(HandoffOutcome.LOGIN_EXPIRED);
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(rows.getFirst().workId())).extracting(row -> row.status().name())
            .containsExactly("LOGIN_EXPIRED", "SKIPPED");
        assertThat(subtasks.findUndeliveredWorkIds(conversation.id())).isEmpty();
    }


    @Test
    @DisplayName("다시 시작한 줄의 옛 카드는 새 로그인을 막지 않고 만료돼도 새 시도를 끝내지 않는다")
    void sweepIgnoresPreviousAttempt() {
        prepareLoginLoop();
        var row = work(1, List.of(List.of())).getFirst();
        var card = loginCard(row);
        jdbc.update("UPDATE delegated_subtask SET status = 'WAITING', current_execution_id = NULL WHERE id = ?", row.id());
        clock.advance(Duration.ofMinutes(10));
        sweep.scheduledSweep();
        assertThat(loginCards.findByPublicId(card).orElseThrow().handoff().outcome()).isEqualTo(HandoffOutcome.LOGIN_EXPIRED);
        assertThat(subtasks.findById(row.id()).orElseThrow().status().name()).isEqualTo("WAITING");
    }


    @Test
    @DisplayName("현재 실행이 다시 맡긴 로그인도 사이트 변경을 먼저 묻고 그만두기 전까지 기존 작업을 유지한다")
    void descendantNeedsSiteChoice() {
        prepareLoginLoop();
        var row = work(1, List.of(List.of())).getFirst();
        var current = execution(answer, row, NOW, NOW.plusSeconds(1), ExecutionStatus.SUCCEEDED);
        var child = execution(current, row, NOW, NOW.plusSeconds(1), ExecutionStatus.SUCCEEDED);
        var card = loginCard(row, child);
        jdbc.update("UPDATE delegated_subtask SET current_execution_id = ? WHERE id = ?", current.id(), row.id());

        var choice = loginRequests.offer(user(), answer, "example.net", "NEW", null, false).orElseThrow();
        assertThat(loginCards.findByPublicId(card).orElseThrow().handoff().closedAt()).isNull();
        assertThat(siteChanges.answer(user(), conversation.id(), choice, "SWITCH").choice()).isEqualTo("SWITCH");
        assertThat(subtasks.findById(row.id()).orElseThrow().status().name()).isEqualTo("STOPPED");
    }


    @Test
    @DisplayName("다시 맡긴 로그인은 교체 때 현재 작업 실행에 연결하고 이전 시도의 같은 작업과 구분한다")
    void descendantMovesWithCurrentAttempt() {
        prepareLoginLoop();
        var row = work(1, List.of(List.of())).getFirst();
        var current = execution(answer, row, NOW, NOW.plusSeconds(1), ExecutionStatus.SUCCEEDED);
        var card = loginCard(row, current);
        jdbc.update("UPDATE delegated_subtask SET current_execution_id = ? WHERE id = ?", current.id(), row.id());
        assertThat(browserLogin.requestLoginAt(user(), answer.id(), "NEW", "example.org", null, false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);
        var replacement = loginCards.findByPublicId(card).orElseThrow().loginReplacementId();
        assertThat(replacement).isNotNull();
        assertThat(subtasks.findById(row.id()).orElseThrow().loginWaitHandoffId()).isEqualTo(replacement);
    }


    @Test
    @DisplayName("손자 실행이 연 로그인이 만료되면 그 로그인을 기다리는 현재 작업도 만료된다")
    void descendantExpiresWithCurrentAttempt() {
        prepareLoginLoop();
        var row = work(1, List.of(List.of())).getFirst();
        var current = execution(answer, row, NOW, NOW.plusSeconds(1), ExecutionStatus.SUCCEEDED);
        loginCard(row, current);
        jdbc.update("UPDATE delegated_subtask SET current_execution_id = ? WHERE id = ?", current.id(), row.id());
        clock.advance(Duration.ofMinutes(10));
        sweep.scheduledSweep();
        assertThat(subtasks.findById(row.id()).orElseThrow().status().name()).isEqualTo("LOGIN_EXPIRED");
    }


    @Test
    @DisplayName("사이트 변경 수락은 이전 카드와 기다리던 일을 같은 트랜잭션에서 그만두며 다시 고르면 첫 선택을 돌려준다")
    void switchesSiteOnce() {
        prepareLoginLoop();
        var row = work(1, List.of(List.of())).getFirst();
        var card = loginCard(row);
        var choice = loginRequests.offer(user(), answer, "example.net", "NEW", null, false).orElseThrow();
        assertThat(loginCards.findByPublicId(card).orElseThrow().handoff().closedAt()).isNull();

        var view = siteChanges.answer(user(), conversation.id(), choice, "SWITCH");

        assertThat(view.choice()).isEqualTo("SWITCH");
        assertThat(siteChanges.answer(user(), conversation.id(), choice, "KEEP")).isEqualTo(view);
        assertThat(loginCards.findByPublicId(card).orElseThrow().handoff().outcome()).isEqualTo(HandoffOutcome.STOPPED);
        assertThat(subtasks.findById(row.id()).orElseThrow().status().name()).isEqualTo("STOPPED");
    }


    @Autowired
    ConnectorSubtaskWaits waits;


    @Test
    @DisplayName("요청한 작업은 사이트 선택과 로그인 전송을 기다리고 새 로그인 카드가 열리면 그 카드를 기다린다")
    void waitsThroughDispatch() {
        prepareLoginLoop();
        var rows = work(2, List.of(List.of(), List.of()));
        loginCard(rows.getFirst());
        var row = rows.getLast();
        var run = execution(answer, row, NOW, NOW.plusSeconds(1), ExecutionStatus.SUCCEEDED);
        jdbc.update("UPDATE delegated_subtask SET status = 'PAUSED', current_execution_id = ? WHERE id = ?", run.id(), row.id());
        var choice = loginRequests.offer(user(), run, "example.net", "NEW", null, false).orElseThrow();
        assertThat(waits.of(row.id(), NOW).human()).isTrue();
        jdbc.update("UPDATE connector_action SET decided_at = ?, login_dispatch = 'CLAIMED' WHERE origin_execution_id = ?",
            Timestamp.from(NOW), run.id());
        assertThat(waits.of(row.id(), NOW).executing()).isTrue();
        action(run, null, "LOGIN", null, null);
        jdbc.update("UPDATE connector_action SET login_dispatch = 'DONE' WHERE origin_execution_id = ? AND tool_name = 'site_change'", run.id());
        assertThat(waits.of(row.id(), NOW).human()).isTrue();
        assertThat(loginCards.findByPublicId(choice)).isPresent();
    }


    @Test
    @DisplayName("사이트를 그대로 두거나 요청한 줄이 다시 시작되면 옛 선택을 기다리지 않는다")
    void releasesSiteChoice() {
        prepareLoginLoop();
        var rows = work(2, List.of(List.of(), List.of()));
        loginCard(rows.getFirst());
        var row = rows.getLast();
        var run = execution(answer, row, NOW, NOW.plusSeconds(1), ExecutionStatus.SUCCEEDED);
        jdbc.update("UPDATE delegated_subtask SET status = 'PAUSED', current_execution_id = ? WHERE id = ?", run.id(), row.id());
        var choice = loginRequests.offer(user(), run, "example.net", "NEW", null, false).orElseThrow();
        jdbc.update("UPDATE delegated_subtask SET current_execution_id = NULL WHERE id = ?", row.id());
        assertThat(waits.of(row.id(), NOW).blocked()).isFalse();
        jdbc.update("UPDATE delegated_subtask SET current_execution_id = ? WHERE id = ?", run.id(), row.id());
        siteChanges.answer(user(), conversation.id(), choice, "KEEP");
        assertThat(waits.of(row.id(), NOW).blocked()).isFalse();
        assertThat(waits.of(row.id(), NOW).inputs()).isNotEmpty();
    }


    @Test
    @DisplayName("사이트를 그대로 두면 열린 로그인과 멈춘 작업을 모두 유지한다")
    void keepsSite() {
        prepareLoginLoop();
        var row = work(1, List.of(List.of())).getFirst();
        var card = loginCard(row);
        var choice = loginRequests.offer(user(), answer, "example.net", "NEW", null, false).orElseThrow();
        assertThat(siteChanges.answer(user(), conversation.id(), choice, "KEEP").choice()).isEqualTo("KEEP");
        assertThat(loginCards.findByPublicId(card).orElseThrow().handoff().closedAt()).isNull();
        assertThat(subtasks.findById(row.id()).orElseThrow().status().name()).isEqualTo("PAUSED");
    }


    @Test
    @DisplayName("두 탭이 동시에 다른 답을 골라도 먼저 접수한 선택으로만 작업을 처리한다")
    void concurrentSiteChoice() throws Exception {
        prepareLoginLoop();
        var row = work(1, List.of(List.of())).getFirst();
        loginCard(row);
        var choice = loginRequests.offer(user(), answer, "example.net", "NEW", null, false).orElseThrow();
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var results = List.of("KEEP", "SWITCH").stream().map(value -> pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return siteChanges.answer(user(), conversation.id(), choice, value).choice();
            })).toList();
            String first = results.getFirst().get(20, TimeUnit.SECONDS);
            assertThat(results.getLast().get(20, TimeUnit.SECONDS)).isEqualTo(first);
            assertThat(subtasks.findById(row.id()).orElseThrow().status().name()).isEqualTo("KEEP".equals(first) ? "PAUSED" : "STOPPED");
        }
    }


    @Test
    @DisplayName("그만둘 일이 없는 이전 로그인 카드는 새 사이트를 요청할 때 선택 없이 정리한다")
    void noTaskToStop() {
        prepareLoginLoop();
        var old = loginCard(null);
        assertThat(loginRequests.offer(user(), answer, "example.net", "NEW", null, false)).isEmpty();
        assertThat(loginCards.findByPublicId(old).orElseThrow().handoff().outcome()).isEqualTo(HandoffOutcome.STOPPED);
    }


    @Test
    @DisplayName("서비스 연결 로그인을 일반 로그인으로 교체해도 기다리던 작업은 새 카드의 완료를 받아 이어 간다")
    void replacesServiceConnectLogin() throws InterruptedException {
        prepareLoginLoop();
        var row = work(1, List.of(List.of())).getFirst();
        var old = loginCard(row);
        var original = loginCards.findByPublicId(old).orElseThrow();
        jdbc.update("UPDATE connector_action SET tool_name = ?, hermes_tool = ? WHERE id = ?", ControlPlaneActions.SERVICE_CONNECT,
            ControlPlaneActions.hermesTool(ControlPlaneActions.SERVICE_CONNECT), original.id());

        assertThat(browserLogin.requestLoginAt(user(), answer.id(), "NEW", "example.org", null, false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);
        var previous = loginCards.findByPublicId(old).orElseThrow();
        assertThat(previous.handoff().outcome()).isEqualTo(HandoffOutcome.SUPERSEDED);
        assertThat(previous.loginReplacementId()).isNotNull();
        assertThat(subtasks.findById(row.id()).orElseThrow().loginWaitHandoffId()).isEqualTo(previous.loginReplacementId());
        loginRequests.loggedIn(user(), "example.org");
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));
        assertThat(subtasks.findById(row.id()).orElseThrow().resumedAt()).isEqualTo(clock.instant());
    }


    @Test
    @DisplayName("같은 사이트의 새 카드는 이전 기다림을 이어받고 자동 로그인 성공으로 한 번만 닫힌다")
    void sameSiteReplacementAndSuccess() throws InterruptedException {
        prepareLoginLoop();
        var row = work(1, List.of(List.of())).getFirst();
        var old = loginCard(row);
        assertThat(browserLogin.requestLoginAt(user(), answer.id(), "NEW", "example.org", null, false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);
        var previous = loginCards.findByPublicId(old).orElseThrow();
        assertThat(previous.handoff().outcome()).isEqualTo(HandoffOutcome.SUPERSEDED);
        assertThat(subtasks.findById(row.id()).orElseThrow().loginWaitHandoffId()).isEqualTo(previous.loginReplacementId());
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));
        assertThat(subtasks.findById(row.id()).orElseThrow().resumedAt()).isNull();
        loginRequests.loggedIn(user(), "example.org");
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));
        assertThat(subtasks.findById(row.id()).orElseThrow().resumedAt()).isEqualTo(clock.instant());
        assertThat(loginCards.findByPublicId(previous.loginReplacementId()).orElseThrow().handoff().outcome()).isEqualTo(HandoffOutcome.DONE);
    }


    @Test
    @DisplayName("다른 입력이 자리를 잡았을 때 자동 로그인 성공이 오면 마침을 다음 점검으로 미룬다")
    void persistsBusySuccess() {
        prepareLoginLoop();
        var card = loginCard(null);
        assertThat(gate.enterCard(owner.id())).isTrue();
        try {
            loginRequests.loggedIn(user(), "example.org");
            assertThat(loginCards.findByPublicId(card).orElseThrow().loginDispatch()).isEqualTo("CONFIRMED");
        } finally {
            gate.leaveCard(owner.id());
        }
        sweep.scheduledSweep();
        assertThat(loginCards.findByPublicId(card).orElseThrow().handoff().outcome()).isEqualTo(HandoffOutcome.DONE);
    }


    @Test
    @DisplayName("교체된 카드의 로그인 완료 안내는 다시 줄 선 뒤부터 새 실행을 연결할 때까지 재개 입력에 남는다")
    void keepsReplacementResultUntilNextRun() {
        var row = work(1, List.of(List.of())).getFirst();
        var origin = execution(answer, row, NOW, NOW.plusSeconds(1), ExecutionStatus.SUCCEEDED);
        var next = execution(answer, null, NOW, NOW.plusSeconds(1), ExecutionStatus.SUCCEEDED);
        jdbc.update("UPDATE delegated_subtask SET status = 'PAUSED', current_execution_id = ? WHERE id = ?", origin.id(), row.id());
        var before = action(origin, null, "LOGIN", NOW.plusSeconds(1), "SUPERSEDED");
        var after = action(next, null, "LOGIN", NOW.plusSeconds(2), "DONE");
        var target = new SiteChangeTarget(before, row.id(), origin.id(), row.updatedAt(), "줄 0");
        assertThat(loginWaits.move(owner.id(), List.of(target), after, next.id())).isOne();

        for (String status : List.of("WAITING", "RUNNING")) {
            jdbc.update("UPDATE delegated_subtask SET status = ? WHERE id = ?", status, row.id());
            assertThat(waits.resumeInput(row.id(), NOW)).contains("로그인을 마쳤어요");
        }
        jdbc.update("UPDATE delegated_subtask SET login_wait_handoff_id = NULL, login_wait_execution_id = NULL WHERE id = ?", row.id());
        assertThat(waits.resumeInput(row.id(), NOW)).isEmpty();
    }


    @Test
    @DisplayName("공유 로그인을 따르는 작업 하나를 그만두면 그 줄의 참조만 지우고 다른 작업의 로그인은 열어 둔다")
    void stoppingFollowerLeavesSharedLoginOpen() {
        var rows = work(2, List.of(List.of(), List.of()));
        var next = execution(answer, null, NOW, NOW.plusSeconds(1), ExecutionStatus.SUCCEEDED);
        var shared = action(next, null, "LOGIN", null, null);
        for (var row : rows) {
            var origin = execution(answer, row, NOW, NOW.plusSeconds(1), ExecutionStatus.SUCCEEDED);
            jdbc.update("UPDATE delegated_subtask SET status = 'PAUSED', current_execution_id = ? WHERE id = ?", origin.id(), row.id());
            var before = action(origin, null, "LOGIN", NOW.plusSeconds(1), "SUPERSEDED");
            var target = new SiteChangeTarget(before, row.id(), origin.id(), row.updatedAt(), "줄");
            assertThat(loginWaits.move(owner.id(), List.of(target), shared, next.id())).isOne();
        }
        var first = rows.getFirst();
        assertThat(waits.of(first.id(), NOW).human()).isTrue();
        assertThat(loginCards.findOwnedBySubtask(owner.id(), first.id())).extracting(card -> card.publicId()).doesNotContain(shared);
        transitions.stop(owner.id(), first.workId(), List.of(first.id()), false, false);
        waits.close(owner.id(), first.id());

        var stopped = subtasks.findById(first.id()).orElseThrow();
        assertThat(stopped.loginWaitHandoffId()).isNull();
        assertThat(stopped.loginWaitExecutionId()).isNull();
        assertThat(loginCards.findByPublicId(shared).orElseThrow().handoff().closedAt()).isNull();
        assertThat(subtasks.loginFollowers(owner.id(), shared, next.id())).extracting(DelegatedSubtask::id).containsExactly(rows.getLast().id());
    }


    @Autowired
    WorkLoopLoginWaits loginWaits;


    @Test
    @DisplayName("이전 로그인만 기다리던 줄을 새 카드로 옮기고 오래된 시도나 다른 사용자의 이동 요청을 거절한다")
    void moveOnlyCurrentLoginWait() {
        var rows = work(2, List.of(List.of(), List.of()));
        var first = rows.getFirst();
        var origin = execution(answer, first, NOW, NOW.plusSeconds(1), ExecutionStatus.SUCCEEDED);
        var next = execution(answer, rows.getLast(), NOW, NOW.plusSeconds(1), ExecutionStatus.SUCCEEDED);
        jdbc.update("UPDATE delegated_subtask SET status = 'PAUSED', current_execution_id = ? WHERE id = ?", origin.id(), first.id());
        UUID before = action(origin, null, "LOGIN", NOW.plusSeconds(1), "SUPERSEDED");
        UUID after = action(next, null, "LOGIN", null, null);
        var stale = new SiteChangeTarget(before, first.id(), origin.id(), first.updatedAt().minusSeconds(1), "줄 0");
        var target = new SiteChangeTarget(before, first.id(), origin.id(), first.updatedAt(), "줄 0");

        assertThat(loginWaits.move(owner.id(), List.of(stale), after, next.id())).isZero();
        assertThat(loginWaits.move(owner.id() + 1, List.of(target), after, next.id())).isZero();
        assertThat(loginWaits.move(owner.id(), List.of(target), after, next.id())).isOne();
        assertThat(loginWaits.move(owner.id(), List.of(target), UUID.randomUUID(), next.id())).isZero();
        assertThat(subtasks.loginFollowers(owner.id(), after, next.id())).extracting(DelegatedSubtask::id).containsExactly(first.id());
        var line = onlyCard().subtasks().getFirst();
        assertThat(line.handoffIds()).containsExactly(after);
        assertThat(line.state()).isEqualTo(SubtaskLineState.NEEDS_ACTION);
    }


    @Test
    @DisplayName("로그인 만료로 마지막 줄이 닫히면 의존 줄에 최초 원인을 남기고 성공한 줄이 있어도 자동 답을 쓰지 않는다")
    void loginExpiryFinishesDependentChain() {
        var rows = work(4, List.of(List.of(), List.of(0), List.of(1), List.of()));
        var first = rows.getFirst();
        var run = execution(answer, first, NOW, NOW.plusSeconds(1), ExecutionStatus.SUCCEEDED);
        jdbc.update("UPDATE delegated_subtask SET status = 'PAUSED', current_execution_id = ? WHERE id = ?", run.id(), first.id());
        jdbc.update("UPDATE delegated_subtask SET status = 'SUCCEEDED' WHERE id = ?", rows.getLast().id());
        clock.advance(Duration.ofMinutes(10));
        assertThat(transitions.expireLoginWait(owner.id(), first.id(), run.id(), first.updatedAt())).isTrue();
        var ended = subtasks.findByWorkIdOrderBySeqAsc(first.workId());
        assertThat(ended).allSatisfy(row -> assertThat(row.workFinishedAt()).isNotNull());
        assertThat(ended).extracting(DelegatedSubtask::workFinishReason).containsExactly("LOGIN_EXPIRED", null, null, null);
        assertThat(ended).extracting(DelegatedSubtask::loginExpiredSubtaskId).containsExactly(first.id(), first.id(), first.id(), null);
        assertThat(subtasks.findUndeliveredWorkIds(conversation.id())).isEmpty();
        var card = onlyCard();
        assertThat(card.partial()).isTrue();
        assertThat(card.summarizing()).isFalse();
        assertThat(card.subtasks()).extracting(SubtaskLineView::state).containsExactly(SubtaskLineState.TIMED_OUT,
            SubtaskLineState.SKIPPED, SubtaskLineState.SKIPPED, SubtaskLineState.SUCCEEDED);
        assertThat(card.subtasks().getFirst().timedOut()).isEqualTo("LOGIN");
    }


    @Autowired
    LoginCardReopens reopens;

    @Autowired
    LoginReopens reopenStates;

    @Autowired
    ConnectorHandoffs closedCards;


    /** 카드를 기한까지 두어 주기 점검이 만료시키게 한다. */
    private void expireLogins() {
        clock.advance(Duration.ofMinutes(10));
        sweep.scheduledSweep();
    }


    /** 차례 정하기를 부르지 않고 다시 열기의 전이만 한다. 되살린 줄이 바로 실행돼 상태가 바뀌지 않게 한다. */
    private void reopenRows(UUID card) {
        assertThat(transitions.<Integer>locked(owner.id(), now -> {
            var found = loginCards.findByPublicId(card).orElseThrow();
            var ids = reopenStates.rows(found).stream().map(DelegatedSubtask::id).toList();
            assertThat(loginCards.moveReopen(found.id(), "REOPENABLE", "REOPENED")).isOne();
            return transitions.reopenLoginExpiredLocked(owner.id(), ids, now);
        })).isPositive();
    }


    private List<String> statuses(DelegatedSubtask row) {
        return subtasks.findByWorkIdOrderBySeqAsc(row.workId()).stream().map(line -> line.status().name()).toList();
    }


    private LoginReopen reopenOf(UUID card) {
        return reopenStates.of(loginCards.findByPublicId(card).orElseThrow());
    }


    private void assertNotReopenable(UUID card) {
        assertThatThrownBy(() -> reopens.reopen(user(), conversation.id(), card)).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_NOT_REOPENABLE));
    }


    @Test
    @DisplayName("하위 작업의 만료된 카드를 두 기기에서 함께 다시 열어도 같은 줄이 한 번만 다시 진행된다")
    void reopensSubtaskOnce() throws Exception {
        var rows = work(2, List.of(List.of(), List.of(0)));
        var card = loginCard(rows.getFirst());
        expireLogins();
        var line = onlyCard().subtasks().getFirst();
        assertThat(line.expiredLogin().handoffId()).isEqualTo(card);
        assertThat(line.expiredLogin().reopen()).isEqualTo(LoginReopen.AVAILABLE);
        long before = runsOf(rows.getFirst());

        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Void> press = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                reopens.reopen(user(), conversation.id(), card);
                return null;
            };
            var first = pool.submit(press);
            var second = pool.submit(press);
            first.get(20, TimeUnit.SECONDS);
            second.get(20, TimeUnit.SECONDS);
        }
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));

        assertThat(runsOf(rows.getFirst())).as("이어 가는 실행은 하나다").isEqualTo(before + 1);
        assertThat(reopenOf(card)).isEqualTo(LoginReopen.REOPENED);
        assertThat(onlyCard().subtasks()).allSatisfy(each -> assertThat(each.expiredLogin()).isNull());
        reopens.reopen(user(), conversation.id(), card);
        assertThat(runsOf(rows.getFirst())).as("이미 연 카드는 다시 눌러도 그대로다").isEqualTo(before + 1);
    }


    private long runsOf(DelegatedSubtask row) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM agent_execution WHERE subtask_id = ?", Long.class, row.id());
    }


    @Test
    @DisplayName("다시 열면 만료 때문에 못 하게 된 뒤 작업만 다시 기다리고, 다른 까닭으로 끝난 줄은 그대로다")
    void reopenRestoresOnlyExpiredDependents() {
        var rows = work(5, List.of(List.of(), List.of(0), List.of(1), List.of(), List.of(3)));
        jdbc.update("UPDATE delegated_subtask SET status = 'FAILED' WHERE id = ?", rows.get(3).id());
        var card = loginCard(rows.getFirst());
        expireLogins();
        assertThat(statuses(rows.getFirst())).containsExactly("LOGIN_EXPIRED", "SKIPPED", "SKIPPED", "FAILED", "SKIPPED");

        reopenRows(card);

        assertThat(statuses(rows.getFirst())).containsExactly("WAITING", "WAITING", "WAITING", "FAILED", "SKIPPED");
        assertThat(subtasks.findByWorkIdOrderBySeqAsc(rows.getFirst().workId())).allSatisfy(row -> {
            assertThat(row.workFinishedAt()).isNull();
            assertThat(row.workFinishReason()).isNull();
            assertThat(row.loginExpiredSubtaskId()).isNull();
        });
        var reopened = subtasks.findById(rows.getFirst().id()).orElseThrow();
        assertThat(reopened.resumedAt()).isEqualTo(clock.instant());
        assertThat(reopened.endedAt()).isNull();
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("앞 작업 둘이 모두 만료됐으면 어느 쪽을 먼저 열든 둘을 기다리던 뒤 작업은 둘 다 연 뒤에 돌아온다")
    void reopensBothExpiredPredecessors(boolean firstFirst) {
        var rows = work(3, List.of(List.of(), List.of(), List.of(0, 1)));
        var one = loginCard(rows.get(0));
        var two = loginCard(rows.get(1));
        expireLogins();
        assertThat(statuses(rows.getFirst())).containsExactly("LOGIN_EXPIRED", "LOGIN_EXPIRED", "SKIPPED");

        reopenRows(firstFirst ? one : two);
        assertThat(statuses(rows.getFirst())).as("다른 만료된 작업이 남아 뒤 작업은 아직 못 한다")
            .containsExactly(firstFirst ? "WAITING" : "LOGIN_EXPIRED", firstFirst ? "LOGIN_EXPIRED" : "WAITING", "SKIPPED");

        reopenRows(firstFirst ? two : one);
        assertThat(statuses(rows.getFirst())).containsExactly("WAITING", "WAITING", "WAITING");
    }


    @Test
    @DisplayName("결과 답이 이미 나간 일도 다시 연 줄이 끝나면 결과 답을 새로 한 번 보낼 일이 된다")
    void reopenedWorkAnswersAgain() {
        var rows = work(2, List.of(List.of(), List.of()));
        var done = execution(answer, rows.getLast(), NOW, NOW.plusSeconds(1), ExecutionStatus.SUCCEEDED);
        var card = loginCard(rows.getFirst());
        expireLogins();
        jdbc.update("UPDATE delegated_subtask SET status = 'SUCCEEDED', current_execution_id = ? WHERE id = ?", done.id(), rows.getLast().id());
        jdbc.update("UPDATE delegated_subtask SET work_finished_at = ?, work_finish_reason = NULL WHERE work_id = ?",
            Timestamp.from(clock.instant()), rows.getFirst().workId());
        jdbc.update("UPDATE agent_execution SET result_delivered_at = ? WHERE subtask_id IN (?, ?)",
            Timestamp.from(clock.instant()), rows.getFirst().id(), rows.getLast().id());
        assertThat(subtasks.findUndeliveredWorkIds(conversation.id())).isEmpty();

        reopenRows(card);
        assertThat(subtasks.findUndeliveredWorkIds(conversation.id())).as("이어 가는 동안에는 결과 답을 쓰지 않는다").isEmpty();
        var resumed = execution(answer, rows.getFirst(), clock.instant(), clock.instant().plusSeconds(1), ExecutionStatus.SUCCEEDED);
        jdbc.update("UPDATE delegated_subtask SET status = 'SUCCEEDED', current_execution_id = ? WHERE id = ?", resumed.id(), rows.getFirst().id());
        jdbc.update("UPDATE delegated_subtask SET work_finished_at = ? WHERE work_id = ?", Timestamp.from(clock.instant()), rows.getFirst().workId());

        assertThat(subtasks.findUndeliveredWorkIds(conversation.id())).containsExactly(rows.getFirst().workId());
    }


    @Test
    @DisplayName("다시 맡긴 실행이 띄운 카드도 만료 뒤 다시 열면 같은 줄이 이어 가는 글을 받는다")
    void reopensDescendantLogin() {
        var row = work(1, List.of(List.of())).getFirst();
        var current = execution(answer, row, NOW, NOW.plusSeconds(1), ExecutionStatus.SUCCEEDED);
        var card = loginCard(row, current);
        jdbc.update("UPDATE delegated_subtask SET current_execution_id = ? WHERE id = ?", current.id(), row.id());
        expireLogins();
        assertThat(reopenOf(card)).isEqualTo(LoginReopen.AVAILABLE);
        assertThat(waits.resumeInput(row.id(), NOW)).as("누르기 전에는 글이 없다").isEmpty();

        reopenRows(card);

        assertThat(subtasks.findById(row.id()).orElseThrow().status().name()).isEqualTo("WAITING");
        assertThat(waits.resumeInput(row.id(), NOW)).isEqualTo(LoginReopens.INSTRUCTION);
    }


    @Test
    @DisplayName("하위 작업이 띄운 연결 카드를 다시 열면 그 줄이 같은 연결 도구를 다시 부르라는 글을 받는다")
    void reopensSubtaskConnectCard() {
        var row = work(1, List.of(List.of())).getFirst();
        var card = loginCard(row);
        jdbc.update("UPDATE connector_action SET tool_name = ?, hermes_tool = ? WHERE id = ?", ControlPlaneActions.SERVICE_CONNECT,
            ControlPlaneActions.hermesTool(ControlPlaneActions.SERVICE_CONNECT), loginCards.findByPublicId(card).orElseThrow().id());
        expireLogins();

        reopenRows(card);

        assertThat(waits.resumeInput(row.id(), NOW)).contains("service_connect 를 url=example.org 의 로그인 주소로 다시");
    }


    @Autowired
    BeanFactory beans;


    @ParameterizedTest(name = "비서가 먼저 요청: {0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("비서의 연결 카드를 함께 기다리다 만료된 하위 작업은 다시 연 뒤 비서와 어느 순서로 연결을 요청해도 로그인을 마칠 때까지 멈춰 있다")
    void sharedConnectCardKeepsSubtaskWaiting(boolean assistantFirst) throws InterruptedException {
        prepareLoginLoop();
        var row = work(1, List.of(List.of())).getFirst();
        loginCard(row);
        UUID shared = connect(assistantRun(), "SHARED");
        assertThat(subtasks.findById(row.id()).orElseThrow().loginWaitHandoffId()).as("하위 작업은 비서의 연결 카드를 기다린다").isEqualTo(shared);
        expireLogins();
        reopenRows(shared);
        assertThat(waits.resumeInput(row.id(), NOW)).contains("service_connect 를 url=example.org 의 로그인 주소로 다시");

        UUID last;
        if (assistantFirst) {
            connect(assistantRun(), "ASSISTANT");
            last = connectAndPause(row);
        } else {
            last = connectAndPause(row);
            assertThat(serviceConnect(assistantRun(), "ASSISTANT")).as("비서는 하위 작업의 카드를 다시 쓴다")
                .containsEntry("reused", true).containsEntry("handoff_id", last.toString());
        }

        backgroundTasks.awaitIdle(Duration.ofSeconds(10));
        assertThat(waits.of(row.id(), clock.instant()).human()).as("로그인 전에는 사람을 기다린다").isTrue();
        assertThat(loginCards.findOfSubtask(row.id())).filteredOn(card -> card.handoff().closedAt() == null).singleElement()
            .satisfies(card -> assertThat(card.publicId()).isEqualTo(last));
        assertThat(subtasks.findById(row.id()).orElseThrow().status().name()).isEqualTo("PAUSED");

        clock.advance(Duration.ofSeconds(5));
        loginRequests.loggedIn(user(), "example.org");
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));
        assertThat(subtasks.findById(row.id()).orElseThrow().resumedAt()).as("로그인을 마치면 이어 간다").isEqualTo(clock.instant());
    }


    @Test
    @DisplayName("하위 작업이 연결 카드를 띄우고 아직 도는 중에 비서가 같은 사이트를 연결하면 실패하지 않고 그 카드를 돌려받는다")
    void assistantReusesCardOfRunningSubtask() {
        prepareLoginLoop();
        var row = work(1, List.of(List.of())).getFirst();
        var run = execution(answer, row, clock.instant(), null, ExecutionStatus.RUNNING);
        running(row, run);
        UUID card = connect(run, "SUBTASK");

        var body = serviceConnect(assistantRun(), "ASSISTANT");

        assertThat(body).containsEntry("status", ServiceConnectRequests.LOGIN_REQUESTED).containsEntry("reused", true)
            .containsEntry("handoff_id", card.toString()).as("새 탭을 열지 않는다").doesNotContainKey("tab_id");
        assertThat(loginCards.findByPublicId(card).orElseThrow().handoff().closedAt()).isNull();
    }


    private Map<String, Object> serviceConnect(AgentExecution run, String tab) {
        return ServiceConnectFixture.loginScreen(beans, tab, "https://example.org/login", "example.org")
            .connect(user(), run.id(), "https://example.org/login", false, (opened, site) -> Optional.empty());
    }


    private AgentExecution assistantRun() {
        return execution(null, null, clock.instant(), clock.instant(), ExecutionStatus.SUCCEEDED);
    }


    /** 하위 작업의 새 실행이 연결을 요청하고 그 카드를 기다리며 멈춘다. */
    private UUID connectAndPause(DelegatedSubtask row) {
        var run = execution(answer, row, clock.instant(), clock.instant(), ExecutionStatus.SUCCEEDED);
        running(row, run);
        // 새 실행을 줄에 연결하면 앞 카드의 기다림을 지운다(attachExecution)
        jdbc.update("UPDATE delegated_subtask SET login_wait_handoff_id = NULL, login_wait_execution_id = NULL WHERE id = ?", row.id());
        UUID card = connect(run, "SUBTASK");
        jdbc.update("UPDATE delegated_subtask SET status = 'PAUSED' WHERE id = ?", row.id());
        return card;
    }


    private UUID connect(AgentExecution run, String tab) {
        var body = serviceConnect(run, tab);
        assertThat(body).containsEntry("status", ServiceConnectRequests.LOGIN_REQUESTED).doesNotContainKey("reused");
        return UUID.fromString(body.get("handoff_id").toString());
    }


    @Test
    @DisplayName("같은 사이트의 새 카드로 기다림이 옮겨진 줄도 그 카드를 다시 열면 이어 가는 글을 받는다")
    void reopensMovedLoginWait() {
        prepareLoginLoop();
        var row = work(1, List.of(List.of())).getFirst();
        var old = loginCard(row);
        assertThat(browserLogin.requestLoginAt(user(), answer.id(), "NEW", "example.org", null, false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);
        var moved = loginCards.findByPublicId(old).orElseThrow().loginReplacementId();
        expireLogins();
        assertThat(subtasks.findById(row.id()).orElseThrow().status().name()).isEqualTo("LOGIN_EXPIRED");
        // 비서가 띄운 카드도 카드 하나로 보이므로 일 카드만 골라 본다
        assertThat(tasks.cards(user(), conversation.id()).cards()).filteredOn(card -> row.workId().equals(card.workId())).singleElement()
            .satisfies(card -> assertThat(card.subtasks().getFirst().expiredLogin().handoffId()).isEqualTo(moved));

        // 카드는 비서가 띄웠다. 비서가 이어 가기 전에 이 줄이 먼저 시작해도 글이 있어야 한다
        transitions.locked(owner.id(), now -> {
            var card = loginCards.findByPublicId(moved).orElseThrow();
            assertThat(loginCards.moveReopen(card.id(), "REOPENABLE", "REOPENING")).isOne();
            return transitions.reopenLoginExpiredLocked(owner.id(), List.of(row.id()), now);
        });

        assertThat(waits.resumeInput(row.id(), NOW)).isEqualTo(LoginReopens.INSTRUCTION);

        // 비서가 이어 가지 못했거나 서버가 다시 떠 카드가 되돌아가도, 이미 다시 줄 선 이 줄은 로그인을 마친 것으로 알지 않는다
        sweep.afterStart();
        assertThat(loginCards.findByPublicId(moved).orElseThrow().loginDispatch()).isEqualTo("REOPENABLE");
        assertThat(waits.resumeInput(row.id(), NOW)).isEqualTo(LoginReopens.INSTRUCTION);

        // 카드가 닫히기 전에 다시 줄 선 줄은 이 카드의 다시 열기로 돌아온 것이 아니다
        jdbc.update("UPDATE delegated_subtask SET resumed_at = ? WHERE id = ?", Timestamp.from(NOW), row.id());
        assertThat(waits.resumeInput(row.id(), NOW)).isEmpty();
    }


    @Test
    @DisplayName("만료 뒤 일을 그만뒀거나 그 줄이 다른 길로 다시 진행됐으면 단추가 없고 요청도 거절한다")
    void refusesReopenWithoutWork() {
        var stopped = work(1, List.of(List.of())).getFirst();
        var stoppedCard = loginCard(stopped);
        var restarted = work(1, List.of(List.of())).getFirst();
        var restartedCard = loginCard(restarted);
        expireLogins();
        jdbc.update("UPDATE delegated_subtask SET work_stopped_at = ? WHERE id = ?", Timestamp.from(clock.instant()), stopped.id());
        jdbc.update("UPDATE delegated_subtask SET status = 'RUNNING', login_expired_subtask_id = NULL WHERE id = ?", restarted.id());

        for (UUID card : List.of(stoppedCard, restartedCard)) {
            assertThat(reopenOf(card)).isNull();
            assertNotReopenable(card);
        }
        assertThat(closedCards.closedLogins(user(), conversation.id(), true)).hasSize(2).allSatisfy(view -> assertThat(view.reopen()).isNull());
        assertThat(statuses(stopped)).containsExactly("LOGIN_EXPIRED");
    }


    @Test
    @DisplayName("사이트가 막은 카드는 만료되지만 다시 열 수 없고, 서버가 다시 떠도 같다. 배포 전에 만료된 카드도 열 수 없다")
    void blockedCardStaysClosed() {
        var rows = work(2, List.of(List.of(), List.of()));
        var blocked = loginCard(rows.getFirst());
        var legacy = loginCard(rows.getLast());
        assertThat(jdbc.update("UPDATE connector_action SET login_dispatch = 'BLOCKED' WHERE id = ?",
            loginCards.findByPublicId(blocked).orElseThrow().id())).isOne();
        expireLogins();
        jdbc.update("UPDATE connector_action SET login_dispatch = NULL WHERE id = ?", loginCards.findByPublicId(legacy).orElseThrow().id());
        sweep.afterStart();

        assertThat(loginCards.findByPublicId(blocked).orElseThrow().handoff().outcome()).isEqualTo(HandoffOutcome.LOGIN_EXPIRED);
        assertThat(reopenOf(blocked)).isEqualTo(LoginReopen.BLOCKED);
        assertThat(reopenOf(legacy)).isNull();
        assertNotReopenable(blocked);
        assertNotReopenable(legacy);
        assertThat(statuses(rows.getFirst())).containsExactly("LOGIN_EXPIRED", "LOGIN_EXPIRED");
    }


    @Test
    @DisplayName("사이트가 막은 카드를 같은 사이트의 새 카드가 대신해도 막힘이 남아, 새 카드가 만료된 뒤 다시 열 수 없다")
    void replacementKeepsBlocked() {
        prepareLoginLoop();
        var row = work(1, List.of(List.of())).getFirst();
        var old = loginCard(row);
        assertThat(jdbc.update("UPDATE connector_action SET login_dispatch = 'BLOCKED' WHERE id = ?",
            loginCards.findByPublicId(old).orElseThrow().id())).isOne();

        assertThat(browserLogin.requestLoginAt(user(), answer.id(), "NEW", "example.org", null, false).status()).isEqualTo(BrowserLoginRequests.REQUESTED);
        var moved = loginCards.findByPublicId(old).orElseThrow().loginReplacementId();
        assertThat(loginCards.findByPublicId(moved).orElseThrow().loginDispatch()).isEqualTo("BLOCKED");

        expireLogins();
        assertThat(reopenOf(moved)).isEqualTo(LoginReopen.BLOCKED);
        assertNotReopenable(moved);
        assertThat(statuses(row)).containsExactly("LOGIN_EXPIRED");
    }


    @Autowired
    LoginCardBlocks blocks;


    @Test
    @DisplayName("다시 열 수 있던 카드도 뒤에 뜬 같은 사이트의 카드가 막히면 다시 열 수 없고, 다른 사이트의 카드는 그대로다. 그 뒤 로그인에 성공하면 다시 열 수 있다")
    void newerBlockedCardClosesOlder() {
        prepareLoginLoop();
        var row = work(1, List.of(List.of())).getFirst();
        var older = loginCard(row);
        var elsewhere = loginCard(work(1, List.of(List.of())).getFirst());
        jdbc.update("UPDATE connector_action SET args_json = ? WHERE id = ?", new ServiceConnectArgs("example.net").json(),
            loginCards.findByPublicId(elsewhere).orElseThrow().id());
        expireLogins();
        assertThat(reopenOf(older)).isEqualTo(LoginReopen.AVAILABLE);

        var newer = loginCard(null);
        blocks.blocked(newer, owner.id(), null);

        assertThat(reopenOf(older)).as("뒤 카드가 아직 열려 있어도 막힌 사이트다").isEqualTo(LoginReopen.BLOCKED);
        assertNotReopenable(older);
        assertThat(statuses(row)).containsExactly("LOGIN_EXPIRED");
        assertThat(reopenOf(elsewhere)).isEqualTo(LoginReopen.AVAILABLE);
        sweep.scheduledSweep();
        assertThat(closedCards.closedLogins(user(), conversation.id(), true)).hasSize(3)
            .allSatisfy(view -> assertThat(view.reopen()).isEqualTo(reopenOf(view.handoffId())));
        assertThat(reopenOf(newer)).isEqualTo(LoginReopen.BLOCKED);

        var finished = loginCard(null);
        loginRequests.loggedIn(user(), "example.org");
        assertThat(loginCards.findByPublicId(finished).orElseThrow().handoff().outcome()).isEqualTo(HandoffOutcome.DONE);
        assertThat(reopenOf(older)).isEqualTo(LoginReopen.AVAILABLE);
        assertThat(reopenOf(newer)).as("막힌 카드 자신은 그대로 막혀 있다").isEqualTo(LoginReopen.BLOCKED);
    }


    @Test
    @DisplayName("사이트 없이 뜬 뒤 카드가 막히면 로그인 기록이 아는 사이트를 카드에 남겨, 같은 사이트의 앞 카드를 다시 열 수 없다")
    void blockedCardWithoutSiteClosesOlder() {
        var older = loginCard(work(1, List.of(List.of())).getFirst());
        expireLogins();
        assertThat(reopenOf(older)).isEqualTo(LoginReopen.AVAILABLE);

        var newer = withoutSite(loginCard(null));
        blocks.blocked(newer, owner.id(), "");
        assertThat(reopenOf(older)).as("사이트를 모르면 앞 카드와 견줄 수 없다").isEqualTo(LoginReopen.AVAILABLE);

        blocks.blocked(newer, owner.id(), "example.org");
        assertThat(loginCards.findByPublicId(newer).orElseThrow().loginSite()).as("막힘을 먼저 적은 카드에도 사이트를 남긴다").isEqualTo("example.org");
        assertThat(reopenOf(older)).isEqualTo(LoginReopen.BLOCKED);
        assertNotReopenable(older);

        blocks.blocked(newer, owner.id(), "");
        assertThat(loginCards.findByPublicId(newer).orElseThrow().loginSite()).as("사이트를 모르는 막힘은 적힌 사이트를 지우지 않는다").isEqualTo("example.org");
    }


    @Test
    @DisplayName("카드에 판매처의 사이트가 먼저 적혔어도 막힐 때 실제 로그인 사이트로 바꿔, 같은 로그인 사이트의 앞 카드를 다시 열 수 없다")
    void blockedCardTakesActualLoginSite() {
        var older = loginCard(work(1, List.of(List.of())).getFirst());
        expireLogins();
        var newer = withoutSite(loginCard(null));
        assertThat(jdbc.update("UPDATE connector_action SET login_site = 'example.net' WHERE id = ?", loginCards.findByPublicId(newer).orElseThrow().id()))
            .isOne();
        assertThat(reopenOf(older)).isEqualTo(LoginReopen.AVAILABLE);

        blocks.blocked(newer, owner.id(), "example.org");

        assertThat(loginCards.findByPublicId(newer).orElseThrow().loginSite()).isEqualTo("example.org");
        assertThat(reopenOf(older)).isEqualTo(LoginReopen.BLOCKED);
        assertNotReopenable(older);
    }


    /** 플러그인이나 구매 준비가 낸 카드처럼 인자에서 사이트를 뺀다. */
    private UUID withoutSite(UUID card) {
        assertThat(jdbc.update("UPDATE connector_action SET args_json = ? WHERE id = ?", new ServiceConnectArgs("").json(),
            loginCards.findByPublicId(card).orElseThrow().id())).isOne();
        return card;
    }


    @Test
    @DisplayName("막힌 뒤 로그인됐는지 확인하지 못한 채 마침으로 닫은 카드는 앞 카드의 막힘을 풀지 않고, 서버가 성공을 확인한 카드는 푼다")
    void onlyConfirmedLoginLiftsBlock() {
        var older = loginCard(work(1, List.of(List.of())).getFirst());
        expireLogins();
        var blocked = loginCard(null);
        blocks.blocked(blocked, owner.id(), null);
        closeDone(blocked);
        assertThat(reopenOf(older)).as("막힌 카드 자신을 확인 없이 마침으로 닫았다").isEqualTo(LoginReopen.BLOCKED);

        closeDone(loginCard(null));
        assertThat(reopenOf(older)).as("뒤 카드를 확인 없이 마침으로 닫았다").isEqualTo(LoginReopen.BLOCKED);
        assertNotReopenable(older);

        var confirmed = loginCard(null);
        loginTurns.confirmedOnSite(loginCards.findByPublicId(confirmed).orElseThrow());
        closeDone(confirmed);
        assertThat(reopenOf(older)).isEqualTo(LoginReopen.AVAILABLE);
    }


    private void closeDone(UUID card) {
        assertThat(closedCards.close(loginCards.findByPublicId(card).orElseThrow(), false, HandoffOutcome.DONE)).isTrue();
    }


    @Test
    @DisplayName("사이트가 적히지 않은 카드는 시간이 지나 닫혀도 다시 열기가 없고 요청도 거절한다")
    void cardWithoutSiteIsNotReopenable() {
        var row = work(1, List.of(List.of())).getFirst();
        var unknown = withoutSite(loginCard(row));
        expireLogins();

        assertThat(statuses(row)).containsExactly("LOGIN_EXPIRED");
        assertThat(reopenOf(unknown)).isNull();
        assertThat(closedCards.closedLogins(user(), conversation.id(), true)).singleElement()
            .satisfies(view -> assertThat(view.reopen()).isNull());
        assertNotReopenable(unknown);
    }


    @Test
    @DisplayName("만료보다 늦게 끝난 판단이 막힘이어도 카드가 막힘으로 바뀌고, 이미 다시 연 카드는 그대로다")
    void lateBlockClosesReopenableCard() {
        var late = loginCard(work(1, List.of(List.of())).getFirst());
        var reopened = loginCard(work(1, List.of(List.of())).getFirst());
        expireLogins();
        reopenRows(reopened);

        blocks.blocked(late, owner.id(), null);
        blocks.blocked(reopened, owner.id(), null);

        assertThat(reopenOf(late)).isEqualTo(LoginReopen.BLOCKED);
        assertNotReopenable(late);
        assertThat(reopenOf(reopened)).isEqualTo(LoginReopen.REOPENED);
    }


    @Test
    @DisplayName("닫힌 로그인 카드가 여럿이어도 다시 열기 상태는 카드 수와 상관없이 함께 읽고, 카드마다 읽은 상태와 같다")
    void readsReopenStatesTogether() {
        loginCard(work(1, List.of(List.of())).getFirst());
        var stopped = work(1, List.of(List.of())).getFirst();
        loginCard(work(1, List.of(List.of())).getFirst());
        loginCard(stopped);
        loginCard(null);
        expireLogins();
        jdbc.update("UPDATE delegated_subtask SET work_stopped_at = ? WHERE id = ?", Timestamp.from(clock.instant()), stopped.id());

        var views = closedCards.closedLogins(user(), conversation.id(), true);
        assertThat(views).hasSize(4).allSatisfy(view -> assertThat(view.reopen()).isEqualTo(reopenOf(view.handoffId())));
        assertThat(views).filteredOn(view -> view.reopen() == LoginReopen.AVAILABLE).hasSize(3);
        // 카드마다 읽는 다른 값(사이트의 공개 이름)이 섞이지 않게, 상태가 없는 같은 카드들의 질의 수와 견준다.
        // 이어 갈 일이 있는 카드를 찾는 질의 하나와, 이어 갈 일이 없는 카드가 다시 맡긴 실행의 것인지 묻는 질의 하나, 뒤에 뜬 카드가
        // 막혔는지 묻는 질의 하나다
        long withStates = closedLoginQueries();
        assertThat(jdbc.update("UPDATE connector_action SET login_dispatch = NULL WHERE login_dispatch = 'REOPENABLE'")).isEqualTo(4);
        assertThat(withStates - closedLoginQueries()).isEqualTo(3);
    }


    private long closedLoginQueries() {
        ThreadSqlCounter.start();
        closedCards.closedLogins(user(), conversation.id(), true);
        return ThreadSqlCounter.stop();
    }


    @Test
    @DisplayName("사이트가 막았던 카드도 사람이 원격 화면에서 로그인을 마치면 보통 카드처럼 닫힌다")
    void blockedCardClosesAfterLogin() {
        prepareLoginLoop();
        var card = loginCard(null);
        jdbc.update("UPDATE connector_action SET login_dispatch = 'BLOCKED' WHERE id = ?", loginCards.findByPublicId(card).orElseThrow().id());
        loginRequests.loggedIn(user(), "example.org");
        assertThat(loginCards.findByPublicId(card).orElseThrow().handoff().outcome()).isEqualTo(HandoffOutcome.DONE);
    }


    @Test
    @DisplayName("현재 실행이 다르거나 유효한 승인을 함께 기다리면 로그인 만료가 하위 작업을 끝내지 않는다")
    void protectsCurrentExecutionAndApproval() {
        var first = work(1, List.of(List.of())).getFirst();
        var run = execution(answer, first, NOW, NOW.plusSeconds(1), ExecutionStatus.SUCCEEDED);
        jdbc.update("UPDATE delegated_subtask SET status = 'PAUSED', current_execution_id = ? WHERE id = ?", run.id(), first.id());
        action(run, "PENDING", null, null, null);
        assertThat(transitions.expireLoginWait(owner.id(), first.id(), answer.id(), first.updatedAt())).isFalse();
        assertThat(transitions.expireLoginWait(owner.id(), first.id(), run.id(), first.updatedAt())).isTrue();
        assertThat(subtasks.findById(first.id()).orElseThrow().status().name()).isEqualTo("PAUSED");
    }


    @Test
    @DisplayName("하위 작업 셋인 일은 저장 직후 카드 하나와 줄 셋이고, 하위 작업 실행은 따로 맡긴 일 카드가 되지 않는다")
    void multiSubtaskWorkIsCardAtOnce() {
        List<DelegatedSubtask> rows = work(3, List.of(List.of(), List.of(0), List.of(0, 1)));
        AgentExecution run = execution(answer, rows.getFirst(), NOW.minusSeconds(120), null, ExecutionStatus.RUNNING);
        running(rows.getFirst(), run);

        TaskCardsView view = tasks.cards(user(), conversation.id());

        assertThat(view.cards()).singleElement().satisfies(card -> {
            assertThat(card.taskId()).isNull();
            assertThat(card.workId()).isEqualTo(rows.getFirst().workId());
            assertThat(card.answerExecutionId()).isEqualTo(answer.id());
            assertThat(card.state()).isEqualTo(TaskCardState.RUNNING);
            assertThat(card.summarizing()).isFalse();
            assertThat(card.subtasks()).extracting(SubtaskLineView::state)
                .containsExactly(SubtaskLineState.RUNNING, SubtaskLineState.WAITING_PREVIOUS, SubtaskLineState.WAITING_PREVIOUS);
            assertThat(card.subtasks()).extracting(SubtaskLineView::name).containsExactly("줄 0", "줄 1", "줄 2");
        });
    }


    @Test
    @DisplayName("/ 스킬로 맡긴 일 카드는 맡긴 시각까지 시작한 마지막 실행 번호를 순서로 주고, 뒤에 시작한 실행은 순서를 바꾸지 않는다. 답이 있는 카드는 순서가 비어 있다")
    void questionCardCarriesOrder() {
        Long workId = work(2, List.of(List.of(), List.of())).getFirst().workId();
        assertThat(onlyCard().orderExecutionId()).isNull();

        jdbc.update("UPDATE delegated_subtask SET origin_execution_id = NULL, question_message_id = 40 WHERE work_id = ?", workId);
        execution(null, null, NOW.plusSeconds(10), NOW.plusSeconds(11), ExecutionStatus.SUCCEEDED);

        assertThat(onlyCard()).satisfies(card -> {
            assertThat(card.anchorMessageId()).isEqualTo(40L);
            assertThat(card.orderExecutionId()).isEqualTo(answer.id());
        });
    }


    @Test
    @DisplayName("하위 작업 하나인 일은 30초 전에는 카드가 아니고 일을 만든 시각 뒤 30초에 다시 읽게 한다")
    void singleSubtaskWorkWaitsThirtySeconds() {
        work(1, List.of(List.of()));

        TaskCardsView early = tasks.cards(user(), conversation.id());
        assertThat(early.cards()).isEmpty();
        assertThat(early.recheckAt()).isEqualTo(NOW.plusSeconds(30));

        clock.advance(Duration.ofSeconds(31));
        assertThat(tasks.cards(user(), conversation.id()).cards()).singleElement()
            .satisfies(card -> assertThat(card.state()).isEqualTo(TaskCardState.RUNNING));
    }


    @Test
    @DisplayName("하위 작업 하나인 일이 30초 안에 성공하면 카드가 없고, 실패했거나 결과 전달이 실패하면 30초 안에 끝나도 카드다")
    void quickWorkIsCardOnlyWhenItNeedsTheUser() {
        Long workId = work(1, List.of(List.of())).getFirst().workId();
        Timestamp finished = Timestamp.from(NOW.plusSeconds(5));
        jdbc.update("UPDATE delegated_subtask SET status = 'SUCCEEDED', work_finished_at = ? WHERE work_id = ?", finished, workId);
        clock.advance(Duration.ofSeconds(31));
        assertThat(tasks.cards(user(), conversation.id()).cards()).isEmpty();

        DeliveryAttemptRef attempt = deliveries.openForWork(
            conversation.id(), List.of(new DeliveryItemRef("WORK", String.valueOf(workId))), null, workId, NOW);
        deliveries.finish(attempt, DeliveryAttemptStatus.FAILED, "INTERNAL_ERROR");
        assertThat(onlyCard().resultDelivery().status()).isEqualTo("FAILED");

        Long failedWork = work(1, List.of(List.of())).getFirst().workId();
        jdbc.update("UPDATE delegated_subtask SET status = 'FAILED', work_finished_at = ? WHERE work_id = ?", finished, failedWork);
        assertThat(tasks.cards(user(), conversation.id()).cards()).extracting(TaskCardView::workId).contains(failedWork);
    }


    @Test
    @DisplayName("다음 turn 이 고쳐 도구 응답으로 받아 간 일은 처음 맡긴 답이 아니라 받아 간 답이 결과다")
    void resultIsTheAnswerThatReceivedIt() {
        List<DelegatedSubtask> rows = work(2, List.of(List.of(), List.of()));
        Long workId = rows.getFirst().workId();
        AgentExecution later = execution(null, null, NOW.minusSeconds(3), NOW.minusSeconds(1), ExecutionStatus.SUCCEEDED);
        for (DelegatedSubtask row : rows) {
            AgentExecution run = execution(answer, row, NOW.minusSeconds(10), NOW.minusSeconds(5), ExecutionStatus.SUCCEEDED);
            jdbc.update("UPDATE agent_execution SET result_delivered_at = ?, result_received_by_execution_id = ? WHERE id = ?",
                Timestamp.from(NOW), later.id(), run.id());
            jdbc.update("UPDATE delegated_subtask SET status = 'SUCCEEDED', current_execution_id = ?, work_finished_at = ? WHERE id = ?",
                run.id(), Timestamp.from(NOW), row.id());
        }

        TaskCardView card = onlyCard();
        assertThat(card.workId()).isEqualTo(workId);
        assertThat(card.state()).isEqualTo(TaskCardState.SUCCEEDED);
        assertThat(card.resultExecutionId()).isEqualTo(later.id());
    }


    @Test
    @DisplayName("한 줄이 로그인 넘기기에서 멈추면 그 줄과 카드가 확인 필요이고 넘기기가 카드에 든다. 넘기기를 닫은 뒤 사람 turn 은 카드에 묶이지 않는다")
    void pausedLineNeedsAction() {
        List<DelegatedSubtask> rows = work(1, List.of(List.of()));
        AgentExecution run = execution(answer, rows.getFirst(), NOW.minusSeconds(10), NOW.minusSeconds(5), ExecutionStatus.SUCCEEDED);
        jdbc.update("UPDATE delegated_subtask SET status = 'PAUSED', current_execution_id = ? WHERE id = ?", run.id(), rows.getFirst().id());
        UUID handoff = action(run, null, "LOGIN", null, null);

        TaskCardView card = onlyCard();
        assertThat(card.state()).isEqualTo(TaskCardState.NEEDS_ACTION);
        assertThat(card.handoffIds()).containsExactly(handoff);
        assertThat(card.subtasks().getFirst().state()).isEqualTo(SubtaskLineState.NEEDS_ACTION);

        jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = 'DONE' WHERE origin_execution_id = ?",
            Timestamp.from(NOW.minusSeconds(3)), run.id());
        jdbc.update("UPDATE delegated_subtask SET status = 'WAITING' WHERE id = ?", rows.getFirst().id());
        execution(null, null, NOW.minusSeconds(2), NOW.minusSeconds(1), ExecutionStatus.SUCCEEDED);

        assertThat(tasks.cards(user(), conversation.id()).cards()).singleElement().satisfies(only -> {
            assertThat(only.workId()).isEqualTo(rows.getFirst().workId());
            assertThat(only.state()).isEqualTo(TaskCardState.RUNNING);
        });
    }


    @Test
    @DisplayName("실행을 시작하지 못한 실패도 전달 전에는 정리 중이고 기다리던 답이 받으면 정리를 끝낸다")
    void startFailureStopsSummarizingWhenReceived() {
        Long workId = work(1, List.of(List.of())).getFirst().workId();
        jdbc.update("UPDATE delegated_subtask SET status = 'FAILED', work_finished_at = ?, start_failure_pending = TRUE WHERE id = ?",
            Timestamp.from(NOW), workId);
        clock.advance(Duration.ofSeconds(31));
        assertThat(onlyCard().summarizing()).isTrue();

        jdbc.update("UPDATE delegated_subtask SET start_failure_pending = FALSE, start_failure_receiver_id = ? WHERE id = ?", answer.id(), workId);
        assertThat(onlyCard().summarizing()).isFalse();
    }


    @Test
    @DisplayName("실행한 줄이 모두 실패해도 전달 전에는 정리 중이고 도구에서 받으면 정리를 끝낸다")
    void failedWorkStopsSummarizingWhenReceived() {
        DelegatedSubtask row = work(1, List.of(List.of())).getFirst();
        AgentExecution run = execution(answer, row, NOW.minusSeconds(10), NOW.minusSeconds(5), ExecutionStatus.FAILED);
        jdbc.update("UPDATE delegated_subtask SET status = 'FAILED', current_execution_id = ?, work_finished_at = ? WHERE id = ?",
            run.id(), Timestamp.from(NOW), row.id());
        clock.advance(Duration.ofSeconds(31));
        assertThat(onlyCard()).satisfies(card -> {
            assertThat(card.summarizing()).isTrue();
            assertThat(card.resultExecutionId()).isNull();
        });

        jdbc.update("UPDATE agent_execution SET result_delivered_at = ?, result_received_by_execution_id = ? WHERE id = ?",
            Timestamp.from(NOW), answer.id(), run.id());
        assertThat(onlyCard()).satisfies(card -> {
            assertThat(card.summarizing()).isFalse();
            assertThat(card.state()).isEqualTo(TaskCardState.FAILED);
            assertThat(card.resultExecutionId()).isNull();
        });
        messages.save(ChatMessage.fromAssistant(conversation.id(), "조회하지 못한 까닭을 정리했어요", answer.id(), NOW));
        assertThat(onlyCard().resultExecutionId()).isEqualTo(answer.id());

        jdbc.update("UPDATE agent_execution SET result_received_by_execution_id = NULL WHERE id = ?", run.id());
        assertThat(onlyCard().resultExecutionId()).isNull();
    }


    @Test
    @DisplayName("실패한 일의 결과 번호는 결과를 전한 줄만 쓰고 서로 다른 수신 기록은 링크하지 않는다")
    void failedWorkIgnoresEarlierStoppedReceipt() {
        List<DelegatedSubtask> rows = work(2, List.of(List.of(), List.of()));
        AgentExecution earlierAnswer = execution(null, null, NOW.minusSeconds(12), NOW.minusSeconds(11), ExecutionStatus.SUCCEEDED);
        AgentExecution earlier = execution(answer, rows.getFirst(), NOW.minusSeconds(10), NOW.minusSeconds(5), ExecutionStatus.FAILED);
        AgentExecution failed = execution(answer, rows.getLast(), NOW.minusSeconds(4), NOW.minusSeconds(2), ExecutionStatus.FAILED);
        jdbc.update("UPDATE delegated_subtask SET status = 'STOPPED', current_execution_id = ?, work_finished_at = ? WHERE id = ?",
            earlier.id(), Timestamp.from(NOW), rows.getFirst().id());
        jdbc.update("UPDATE delegated_subtask SET status = 'FAILED', current_execution_id = ?, work_finished_at = ? WHERE id = ?",
            failed.id(), Timestamp.from(NOW), rows.getLast().id());
        jdbc.update("UPDATE agent_execution SET result_delivered_at = ?, result_received_by_execution_id = ? WHERE id = ?",
            Timestamp.from(NOW), earlierAnswer.id(), earlier.id());
        jdbc.update("UPDATE agent_execution SET result_delivered_at = ?, result_received_by_execution_id = ? WHERE id = ?",
            Timestamp.from(NOW), answer.id(), failed.id());
        messages.save(ChatMessage.fromAssistant(conversation.id(), "앞의 다른 답", earlierAnswer.id(), NOW.minusSeconds(11)));
        messages.save(ChatMessage.fromAssistant(conversation.id(), "이번 조회 실패 까닭", answer.id(), NOW));

        assertThat(onlyCard()).satisfies(card -> {
            assertThat(card.state()).isEqualTo(TaskCardState.FAILED);
            assertThat(card.resultExecutionId()).isEqualTo(answer.id());
        });

        jdbc.update("UPDATE delegated_subtask SET status = 'FAILED' WHERE id = ?", rows.getFirst().id());
        assertThat(onlyCard().resultExecutionId()).isNull();
    }


    @Test
    @DisplayName("모두 실패한 일도 결과 답을 전한 뒤에만 그 답의 실행 번호를 준다")
    void failedWorkResultAfterDelivery() {
        List<DelegatedSubtask> rows = work(2, List.of(List.of(), List.of()));
        Long workId = rows.getFirst().workId();
        for (DelegatedSubtask row : rows) {
            AgentExecution run = execution(answer, row, NOW.minusSeconds(10), NOW.minusSeconds(5), ExecutionStatus.FAILED);
            jdbc.update("UPDATE delegated_subtask SET status = 'FAILED', current_execution_id = ?, work_finished_at = ? WHERE id = ?",
                run.id(), Timestamp.from(NOW), row.id());
        }
        assertThat(onlyCard()).satisfies(card -> {
            assertThat(card.state()).isEqualTo(TaskCardState.RUNNING);
            assertThat(card.resultExecutionId()).isNull();
        });

        DeliveryAttemptRef attempt = deliveries.openForWork(
            conversation.id(), List.of(new DeliveryItemRef("WORK", String.valueOf(workId))), null, workId, NOW);
        AgentExecution resultAnswer = execution(null, null, NOW, NOW.plusSeconds(1), ExecutionStatus.SUCCEEDED);
        deliveries.attachExecution(attempt, resultAnswer.id());
        assertThat(onlyCard().resultExecutionId()).isNull();

        deliveries.finish(attempt, DeliveryAttemptStatus.FAILED, "INTERNAL_ERROR");
        assertThat(onlyCard()).satisfies(card -> {
            assertThat(card.state()).isEqualTo(TaskCardState.FAILED);
            assertThat(card.resultDelivery().status()).isEqualTo("FAILED");
            assertThat(card.resultExecutionId()).isNull();
        });

        jdbc.update("UPDATE result_delivery SET status = 'DELIVERED', last_attempt_status = 'SUCCEEDED' WHERE id = ?", attempt.deliveryId());
        assertThat(onlyCard()).satisfies(card -> {
            assertThat(card.state()).isEqualTo(TaskCardState.FAILED);
            assertThat(card.resultExecutionId()).isNull();
        });
        messages.save(ChatMessage.fromAssistant(conversation.id(), "두 조회 모두 열리지 않았어요", resultAnswer.id(), NOW.plusSeconds(1)));
        assertThat(onlyCard().resultExecutionId()).isEqualTo(resultAnswer.id());

        AppUser other = users.save(AppUser.of("failed-result-other@example.com", "다른 주인", 1L, UserRole.MEMBER));
        Conversation otherRoom = conversations.save(Conversation.startedBy(other.id(), "다른 대화", agent.id(), NOW));
        AgentExecution unrelated = executions.save(AgentExecution.builder().userId(other.id()).conversationId(otherRoom.id())
            .agentId(agent.id()).profileName(PROFILE).costMode(CostMode.SUBSCRIPTION).status(ExecutionStatus.SUCCEEDED)
            .timing(NOW, NOW.plusSeconds(1)).build());
        messages.save(ChatMessage.fromAssistant(otherRoom.id(), "다른 대화의 답", unrelated.id(), NOW.plusSeconds(1)));
        // 잘못 연결된 영수증도 다른 대화의 결과 답을 가리켜서는 안 된다.
        jdbc.update("UPDATE result_delivery SET last_attempt_execution_id = ? WHERE id = ?", unrelated.id(), attempt.deliveryId());
        assertThat(onlyCard().resultExecutionId()).isNull();
    }


    @Test
    @DisplayName("모두 끝나 결과 답 전이면 결과를 정리하는 중이고, 결과 답이 끝나면 끝남과 결과 답으로, 실패하면 다시 전달 묶음만 준다")
    void summarizingThenResult() {
        List<DelegatedSubtask> rows = work(2, List.of(List.of(), List.of()));
        Long workId = rows.getFirst().workId();
        jdbc.update("UPDATE delegated_subtask SET status = 'SUCCEEDED', work_finished_at = ? WHERE work_id = ?", Timestamp.from(NOW), workId);

        TaskCardView summarizing = onlyCard();
        assertThat(summarizing.state()).isEqualTo(TaskCardState.RUNNING);
        assertThat(summarizing.summarizing()).isTrue();

        DeliveryAttemptRef attempt = deliveries.openForWork(
            conversation.id(), List.of(new DeliveryItemRef("WORK", String.valueOf(workId))), null, workId, NOW);
        AgentExecution resultAnswer = execution(null, null, NOW, NOW.plusSeconds(1), ExecutionStatus.SUCCEEDED);
        deliveries.attachExecution(attempt, resultAnswer.id());
        deliveries.finish(attempt, DeliveryAttemptStatus.FAILED, "INTERNAL_ERROR");

        TaskCardView failed = onlyCard();
        assertThat(failed.state()).isEqualTo(TaskCardState.SUCCEEDED);
        assertThat(failed.summarizing()).isFalse();
        assertThat(failed.resultDelivery().status()).isEqualTo("FAILED");
        assertThat(failed.resultExecutionId()).as("실패한 시도의 실행에는 답 메시지가 없다").isNull();

        jdbc.update("UPDATE result_delivery SET status = 'DELIVERED', last_attempt_status = 'SUCCEEDED' WHERE id = ?", attempt.deliveryId());
        TaskCardView done = onlyCard();
        assertThat(done.state()).isEqualTo(TaskCardState.SUCCEEDED);
        assertThat(done.resultExecutionId()).isEqualTo(resultAnswer.id());
    }


    @Test
    @DisplayName("일 그만두기 뒤 그 일 카드는 그만둠이고, 다른 사용자의 카드에는 이 일이 없다")
    void stoppedWorkCard() {
        List<DelegatedSubtask> rows = work(2, List.of(List.of(), List.of(0)));
        Long workId = rows.getFirst().workId();

        scheduler.stopWork(owner.id(), conversation.id(), workId);

        assertThat(tasks.work(user(), conversation.id(), workId)).hasValueSatisfying(card -> {
            assertThat(card.state()).isEqualTo(TaskCardState.STOPPED);
            assertThat(card.subtasks()).extracting(SubtaskLineView::state).containsOnly(SubtaskLineState.STOPPED);
        });
        AppUser other = users.save(AppUser.of("work-cards-other@example.com", "남", 1L, UserRole.MEMBER));
        CurrentUser stranger = new CurrentUser(other.id(), other.email(), "남", 1L, UserRole.MEMBER);
        assertThat(tasks.cards(stranger, conversation.id()).cards()).isEmpty();
    }


    @Test
    @DisplayName("줄의 보고가 카드 줄에 보이고 가린 칸은 전후가 없다. 끝남인 줄에 반영하지 않은 칸이 남으면 일부 끝남이고 실패한 줄의 보고는 세지 않는다")
    void reportsOnLinesAndPartial() {
        List<DelegatedSubtask> rows = work(2, List.of(List.of(), List.of()));
        Long workId = rows.getFirst().workId();
        jdbc.update("UPDATE delegated_subtask SET status = 'SUCCEEDED', work_finished_at = ? WHERE id = ?", Timestamp.from(NOW), rows.get(0).id());
        jdbc.update("UPDATE delegated_subtask SET status = 'FAILED', work_finished_at = ? WHERE id = ?", Timestamp.from(NOW), rows.get(1).id());
        report(rows.get(0), APPLIED_REPORT);
        report(rows.get(1), WAITING_REPORT);
        DeliveryAttemptRef attempt = deliveries.openForWork(
            conversation.id(), List.of(new DeliveryItemRef("WORK", String.valueOf(workId))), null, workId, NOW);
        deliveries.finish(attempt, DeliveryAttemptStatus.FAILED, "INTERNAL_ERROR");

        TaskCardView card = onlyCard();
        assertThat(card.state()).isEqualTo(TaskCardState.SUCCEEDED);
        assertThat(card.partial()).as("실패한 줄의 기다림 칸은 세지 않는다").isFalse();
        SubtaskReportView shown = card.subtasks().getFirst().report();
        assertThat(shown.kind()).isEqualTo("ledger");
        assertThat(shown.summary()).isEqualTo("가계부를 정리했어요");
        assertThat(shown.view()).isEqualTo(new SubtaskReportView.SiteLink("가계부", "https://example.com/ledger"));
        assertThat(shown.fields()).extracting(SubtaskReportView.Field::name).containsExactly("금액", "이메일");
        assertThat(shown.fields().get(0).after()).isEqualTo("12,800원");
        assertThat(shown.fields().get(1)).satisfies(field -> {
            assertThat(field.sensitive()).isTrue();
            assertThat(field.before()).isNull();
            assertThat(field.after()).isNull();
        });

        jdbc.update("UPDATE delegated_subtask SET status = 'SUCCEEDED' WHERE id = ?", rows.get(1).id());
        assertThat(onlyCard().partial()).isTrue();

        report(rows.get(1), APPLIED_REPORT);
        assertThat(onlyCard().partial()).isFalse();
    }


    @ParameterizedTest(name = "{0}, 지금 실행이 남긴 보고 {1}, 마지막 전이 뒤 보고 {2} 이면 보임 {3}")
    @CsvSource({
        "PAUSED, true, false, true",
        "BROWSER_WAIT, true, false, true",
        "WAITING, true, false, false",
        "RUNNING, true, false, false",
        "RUNNING, false, false, false",
        "BROWSER_WAIT, false, false, false",
        "PAUSED, false, false, false",
        "RUNNING, true, true, true",
        "FAILED, false, false, true",
        "STOPPED, false, false, true"})
    @DisplayName("멈춘 줄은 멈출 때의 보고를 보이고, 이어서 도는 줄은 새 보고가 올 때까지 옛 보고를 보이지 않는다. 끝난 줄은 마지막 보고를 그대로 보인다")
    void hidesReportFromBeforeTheResume(String status, boolean byCurrentRun, boolean afterTransition, boolean shown) {
        DelegatedSubtask row = work(2, List.of(List.of(), List.of())).getFirst();
        AgentExecution before = execution(answer, row, NOW.minusSeconds(120), NOW.minusSeconds(60), ExecutionStatus.SUCCEEDED);
        AgentExecution current = byCurrentRun ? before : execution(answer, row, NOW.minusSeconds(30), null, ExecutionStatus.RUNNING);
        moveTo(row, status, current);

        report(row, loginWaitReport(false, before, afterTransition ? NOW.plusSeconds(1) : NOW.minusSeconds(61)));

        SubtaskReportView report = onlyCard().subtasks().getFirst().report();
        assertThat(report != null).isEqualTo(shown);
        if (shown) {
            assertThat(report.summary()).isEqualTo("CGV 로그인: 로그인 대기");
        }
    }


    @Test
    @DisplayName("단계 보고를 남기고 이어서 도는 줄은 단계는 그대로 보이고 멈추기 전의 결과 한 줄만 보이지 않는다")
    void keepsStagesButHidesOldSummaryWhileResumed() {
        DelegatedSubtask row = work(2, List.of(List.of(), List.of())).getFirst();
        AgentExecution before = execution(answer, row, NOW.minusSeconds(120), NOW.minusSeconds(60), ExecutionStatus.SUCCEEDED);
        AgentExecution current = execution(answer, row, NOW.minusSeconds(30), null, ExecutionStatus.RUNNING);
        report(row, loginWaitReport(true, before, NOW.minusSeconds(61)));

        moveTo(row, "PAUSED", before);
        assertThat(onlyCard().subtasks().getFirst().report().summary()).isEqualTo("CGV 로그인: 로그인 대기");

        moveTo(row, "RUNNING", current);
        SubtaskReportView resumed = onlyCard().subtasks().getFirst().report();
        assertThat(resumed.steps()).isTrue();
        assertThat(resumed.summary()).isNull();
        assertThat(resumed.fields()).extracting(SubtaskReportView.Field::name).containsExactly("CGV 로그인");
    }


    @Test
    @DisplayName("둘 이상인 일은 일 이름을 내고 맡긴 시각은 다시 줄 서도 첫 줄을 만든 시각이다. 조작 수와 마지막 조작 시각은 손자 실행까지 마친 도구 호출로 센다")
    void workTitleStartedAtAndStepCount() {
        List<DelegatedSubtask> rows = work(2, List.of(List.of(), List.of(0)), "이번 달 가계부 정리");
        AgentExecution run = execution(answer, rows.getFirst(), NOW.minusSeconds(60), null, ExecutionStatus.RUNNING);
        running(rows.getFirst(), run);
        AgentExecution grandchild = execution(run, rows.getFirst(), NOW.minusSeconds(30), NOW.minusSeconds(10), ExecutionStatus.SUCCEEDED);
        event(run, 1, "TOOL_STARTED");
        event(run, 2, "TOOL_COMPLETED");
        event(run, 3, "TOOL_COMPLETED");
        event(grandchild, 1, "TOOL_COMPLETED", NOW.plusSeconds(5));
        jdbc.update("UPDATE delegated_subtask SET queued_at = ? WHERE work_id = ?", Timestamp.from(NOW.plusSeconds(90)), rows.getFirst().workId());

        TaskCardView card = onlyCard();
        assertThat(card.workTitle()).isEqualTo("이번 달 가계부 정리");
        assertThat(card.title()).isNull();
        assertThat(card.startedAt()).isEqualTo(rows.getFirst().createdAt());
        assertThat(card.subtasks()).extracting(SubtaskLineView::stepCount).containsExactly(3L, 0L);
        assertThat(card.subtasks()).extracting(SubtaskLineView::lastStepAt).containsExactly(NOW.plusSeconds(5), null);
        assertThat(card.subtasks()).extracting(SubtaskLineView::report).containsOnlyNulls();
        assertThat(card.partial()).isFalse();
    }


    @Test
    @DisplayName("하나인 일은 일 이름이 있어도 내지 않는다")
    void singleWorkHasNoWorkTitle() {
        work(1, List.of(List.of()), "두유 주문");
        clock.advance(Duration.ofSeconds(31));

        assertThat(onlyCard().workTitle()).isNull();
    }


    @Test
    @DisplayName("브라우저 대기 줄의 한 줄은 차례 줄에서 읽은 앞에 선 수다")
    void browserWaitLineShowsAhead() {
        List<DelegatedSubtask> rows = work(2, List.of(List.of(), List.of()));
        AgentExecution run = execution(answer, rows.getFirst(), NOW.minusSeconds(60), null, ExecutionStatus.RUNNING);
        running(rows.getFirst(), run);
        jdbc.update("UPDATE delegated_subtask SET status = 'BROWSER_WAIT', paused_at = ? WHERE id = ?", Timestamp.from(NOW), rows.get(1).id());
        browserTurns.request(owner.id(), BrowserTurnKeys.subtask(rows.getFirst().id()), conversation.id(), true);
        browserTurns.enqueueBlocked(owner.id(), BrowserTurnKeys.subtask(rows.get(1).id()));

        TaskCardView card = onlyCard();

        assertThat(card.state()).isEqualTo(TaskCardState.RUNNING);
        SubtaskLineView waiting = card.subtasks().get(1);
        assertThat(waiting.state()).isEqualTo(SubtaskLineState.BROWSER_WAIT);
        assertThat(waiting.progress().text()).isEqualTo("다른 작업이 브라우저를 쓰는 중이에요 · 앞에 1건");
        assertThat(waiting.progress().browserWait()).isEqualTo(new TaskCardProgress.BrowserWait(TaskCardProgress.BrowserWait.OTHER, 1, null));
    }


    @Test
    @DisplayName("확인을 기다리며 화면을 붙잡은 대화의 제목과 링크를 보이고, 지웠으면 둘 다 뺀다")
    void browserWaitLineShowsHeldConversation() {
        List<DelegatedSubtask> rows = work(1, List.of(List.of()));
        clock.advance(Duration.ofSeconds(31));
        jdbc.update("UPDATE delegated_subtask SET status = 'BROWSER_WAIT', paused_at = ? WHERE id = ?", Timestamp.from(clock.instant()), rows.getFirst().id());
        Conversation holding = conversations.save(Conversation.startedBy(owner.id(), "승인을 기다리는 대화", agent.id(), NOW));
        browserTurns.request(owner.id(), "turn:held-own", holding.id(), false);
        browserSeats.release(owner.id(), "turn:held-own");
        browserTurns.request(owner.id(), BrowserTurnKeys.subtask(rows.getFirst().id()), conversation.id(), true);

        SubtaskLineView waiting = onlyCard().subtasks().getFirst();

        assertThat(waiting.state()).isEqualTo(SubtaskLineState.BROWSER_WAIT);
        assertThat(waiting.progress().text()).isEqualTo("‘승인을 기다리는 대화’ 대화의 작업이 확인을 기다리며 브라우저를 붙잡고 있어요");
        assertThat(waiting.progress().browserWait())
            .isEqualTo(new TaskCardProgress.BrowserWait(TaskCardProgress.BrowserWait.HELD, 0, holding.publicId()));

        // 붙잡은 대화를 지우면 열 수 없는 대화라 번호를 뺀다
        jdbc.update("UPDATE conversation SET deleted_at = ? WHERE id = ?", Timestamp.from(clock.instant()), holding.id());

        TaskCardProgress hidden = onlyCard().subtasks().getFirst().progress();
        assertThat(hidden.text()).isEqualTo("다른 작업이 확인을 기다리며 브라우저를 붙잡고 있어요");
        assertThat(hidden.browserWait()).isEqualTo(new TaskCardProgress.BrowserWait(TaskCardProgress.BrowserWait.HELD, 0, null));
    }


    @Test
    @DisplayName("브라우저 대기가 된 때부터 10분이 지나 줄에서 뺀 줄은 시간 지남이고 까닭이 BROWSER 다")
    void browserWaitTimesOut() {
        List<DelegatedSubtask> rows = work(2, List.of(List.of(), List.of()));
        AgentExecution run = execution(answer, rows.getFirst(), NOW.minusSeconds(60), null, ExecutionStatus.RUNNING);
        running(rows.getFirst(), run);
        jdbc.update("UPDATE delegated_subtask SET status = 'BROWSER_WAIT', paused_at = ? WHERE id = ?", Timestamp.from(NOW), rows.get(1).id());
        browserTurns.request(owner.id(), BrowserTurnKeys.subtask(rows.getFirst().id()), conversation.id(), true);
        String waitingKey = BrowserTurnKeys.subtask(rows.get(1).id());
        browserTurns.keepBlocked(owner.id(), waitingKey, NOW);
        assertThat(onlyCard().subtasks().get(1).timedOut()).isNull();

        clock.advance(Duration.ofMinutes(10));
        browserTurns.keepBlocked(owner.id(), waitingKey, NOW);

        SubtaskLineView line = onlyCard().subtasks().get(1);
        assertThat(line.state()).isEqualTo(SubtaskLineState.TIMED_OUT);
        assertThat(line.timedOut()).isEqualTo(SubtaskLineView.TIMED_OUT_BROWSER);
        assertThat(browserTurns.known(owner.id(), waitingKey)).isFalse();
    }


    /** 맡긴 답 아래 일 하나를 저장한다. {@code after} 는 줄마다 앞 줄의 순번이다. */
    private List<DelegatedSubtask> work(int size, List<List<Integer>> after) {
        return work(size, after, null);
    }


    /** 일 이름을 붙여 일 하나를 저장한다. 이름은 암호화하지 않고 넣는다. */
    private List<DelegatedSubtask> work(int size, List<List<Integer>> after, String workTitle) {
        List<DelegatedSubtask> saved = new ArrayList<>();
        for (int seq = 0; seq < size; seq++) {
            List<Long> dependsOn = after.get(seq).stream().map(index -> saved.get(index).id()).toList();
            Long workId = saved.isEmpty() ? null : saved.getFirst().id();
            DelegatedSubtask row = subtasks.save(DelegatedSubtask.waiting(
                workId, seq, "work-cards-" + UUID.randomUUID(), owner.id(), conversation.id(), answer.id(), null,
                agent.id(), "줄 " + seq, "지시 " + seq, dependsOn, "fos-" + UUID.randomUUID(), workTitle, NOW));
            if (workId == null) {
                jdbc.update("UPDATE delegated_subtask SET work_id = id WHERE id = ?", row.id());
            }
            saved.add(subtasks.findById(row.id()).orElseThrow());
        }
        return saved;
    }


    /** 보고 JSON 을 암호화하지 않고 넣는다. 가림과 암호화를 거치는 길은 {@code McpReportToolTest} 가 본다. */
    private void report(DelegatedSubtask row, String json) {
        jdbc.update("UPDATE delegated_subtask SET report_text = ?, report_key_id = NULL WHERE id = ?", json, row.id());
    }


    /** 로그인을 기다리며 멈추기 직전에 남긴 보고다. */
    private static String loginWaitReport(boolean steps, AgentExecution by, Instant at) {
        return """
            {"summary":"CGV 로그인: 로그인 대기","steps":%s,"executionId":%d,"reportedAt":"%s",
             "fields":[{"name":"CGV 로그인","state":"waiting","waitLabel":"로그인 대기","sensitive":false}]}
            """.formatted(steps, by.id(), at);
    }


    /** 줄을 {@code NOW} 에 그 상태로 바꾼다. */
    private void moveTo(DelegatedSubtask row, String status, AgentExecution current) {
        jdbc.update("UPDATE delegated_subtask SET status = ?, current_execution_id = ?, updated_at = ? WHERE id = ?",
            status, current.id(), Timestamp.from(NOW), row.id());
    }


    private void event(AgentExecution run, int sequence, String type) {
        event(run, sequence, type, NOW);
    }


    private void event(AgentExecution run, int sequence, String type, Instant at) {
        jdbc.update("INSERT INTO execution_event (execution_id, sequence, event_type, tool_name, occurred_at) VALUES (?, ?, ?, 'browser_click', ?)",
            run.id(), sequence, type, Timestamp.from(at));
    }


    private void running(DelegatedSubtask row, AgentExecution run) {
        jdbc.update("UPDATE delegated_subtask SET status = 'RUNNING', current_execution_id = ? WHERE id = ?", run.id(), row.id());
    }


    /** 실행 줄이다. 하위 작업이 있으면 그 하위 작업의 실행으로 적는다. */
    private AgentExecution execution(
        AgentExecution parent, DelegatedSubtask subtask, Instant startedAt, Instant finishedAt, ExecutionStatus status) {
        AgentExecution.Builder builder = AgentExecution.builder()
            .userId(owner.id())
            .conversationId(conversation.id())
            .agentId(agent.id())
            .profileName(PROFILE)
            .costMode(CostMode.SUBSCRIPTION)
            .status(status);
        if (parent != null) {
            builder.parentExecutionId(parent.id()).rootExecutionId(parent.treeRootId()).delegationKey("work-" + UUID.randomUUID());
        }
        if (finishedAt == null) {
            builder.startedAt(startedAt);
        } else {
            builder.timing(startedAt, finishedAt);
        }
        AgentExecution saved = executions.save(builder.build());
        if (subtask != null) {
            jdbc.update("UPDATE agent_execution SET subtask_id = ? WHERE id = ?", subtask.id(), saved.id());
        }
        return executions.findById(saved.id()).orElseThrow();
    }


    private UUID action(AgentExecution origin, String status, String need, Instant closedAt, String outcome) {
        UUID publicId = UUID.randomUUID();
        byte[] bytes = ByteBuffer.allocate(16).putLong(publicId.getMostSignificantBits()).putLong(publicId.getLeastSignificantBits()).array();
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision,"
                + " passed, status, origin_execution_id, conversation_id, dedupe_key, args_sha256, created_at, handoff_need,"
                + " handoff_at, handoff_closed_at, handoff_outcome)"
                + " VALUES (?, ?, ?, 'work-cards', 'search_products', 'mcp__work_cards__search_products', 'READ',"
                + " 'ALLOWED', TRUE, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            bytes, owner.id(), agent.id(), status, origin.id(), conversation.id(), UUID.randomUUID().toString(), "0".repeat(64),
            Timestamp.from(origin.startedAt()), need, need == null ? null : Timestamp.from(origin.startedAt()),
            closedAt == null ? null : Timestamp.from(closedAt), outcome);
        return publicId;
    }


    private TaskCardView onlyCard() {
        List<TaskCardView> cards = tasks.cards(user(), conversation.id()).cards();
        assertThat(cards).hasSize(1);
        return cards.getFirst();
    }


    private CurrentUser user() {
        return new CurrentUser(owner.id(), owner.email(), "주인", 1L, UserRole.MEMBER);
    }
}
