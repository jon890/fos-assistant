package com.bifos.assistant.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.shared.contract.connectors.ScheduledTaskStateView;
import com.bifos.assistant.shared.contract.connectors.ScheduledTaskStatusView;
import com.bifos.assistant.connector.connection.domain.ConnectionFields;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.domain.ConnectorField;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorScheduledTask;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.task.application.ConnectorScheduledTasks;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 플러그인이 선언한 정기 작업이 연결의 수명을 따라 만들어지고 멈추고 다시 켜지는지 본다(docs/features/proactive/spending-review/design.md 의
 * 「연결이 만든 작업의 수명」, spec REQ6, DECISION11, DECISION12).
 */
@BackendIntegrationTest
class ConnectorScheduledTasksTest {

    /** Asia/Seoul 2026-12-01 06:00 이다. */
    private static final Instant NOW = Instant.parse("2026-11-30T21:00:00Z");
    private static final String BOOK = "demo-book";
    private static final ConnectorScheduledTask REVIEW = new ConnectorScheduledTask("month-end-review", "말일 지출 리뷰", "지출을 리뷰한다", "0 20 L * *", "book");
    private static final ConnectorScheduledTask WEEKLY = new ConnectorScheduledTask("weekly", "주간 정리", "주간 정리를 한다", "0 9 * * 1", "book");

    @Autowired
    ConnectorScheduledTasks scheduled;

    @Autowired
    TaskService taskService;

    @Autowired
    TaskRepository tasks;

    @Autowired
    TaskRunRepository runs;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    TestClock clock;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    private CurrentUser owner;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        clean();
        declare(REVIEW);
        owner = member(false);
    }


    @AfterEach
    void tearDown() {
        clean();
    }


    @Test
    @DisplayName("연결이 준비되면 선언대로 켜진 작업 하나가 말일 20:00(Asia/Seoul)에 생기고, 다시 불러도 늘지 않는다")
    void readyCreatesOneTaskAtMonthEnd() {
        readyNow(owner);
        scheduled.ready(owner, BOOK);

        assertThat(connectorTasks()).singleElement().satisfies(task -> {
            assertThat(task.kind()).isEqualTo(TaskKind.TURN);
            assertThat(task.state()).isEqualTo(TaskState.ACTIVE);
            assertThat(task.title()).isEqualTo("말일 지출 리뷰");
            assertThat(task.instruction()).isEqualTo("지출을 리뷰한다");
            assertThat(task.cronExpr()).isEqualTo("0 20 L * *");
            assertThat(task.missedPolicy()).isEqualTo(MissedPolicy.SKIP);
            assertThat(task.notifyPolicy()).isEqualTo(NotifyPolicy.ALWAYS);
            assertThat(task.modelTier()).isNull();
            assertThat(task.nextFireAt()).isEqualTo(Instant.parse("2026-12-31T11:00:00Z"));
            assertThat(task.connectorOrigin().connectorId()).isEqualTo(BOOK);
            assertThat(task.connectorOrigin().taskKey()).isEqualTo("month-end-review");
        });
    }


    @Test
    @DisplayName("해제하면 멈추고 다시 연결하면 지금 뒤 다음 시각으로 켜진다. 멈춘 동안의 말일은 놓친 발화로 세지 않는다")
    void disconnectPausesAndReconnectResumes() {
        readyNow(owner);

        disconnectNow(owner);
        Task paused = connectorTasks().getFirst();
        assertThat(paused.state()).isEqualTo(TaskState.PAUSED);
        assertThat(paused.connectorOrigin().pausedAt()).isEqualTo(NOW);

        clock.set(Instant.parse("2027-01-05T00:00:00Z"));
        readyNow(owner);
        Task resumed = connectorTasks().getFirst();
        assertThat(resumed.state()).isEqualTo(TaskState.ACTIVE);
        assertThat(resumed.connectorOrigin().pausedAt()).isNull();
        assertThat(resumed.nextFireAt()).isEqualTo(Instant.parse("2027-01-31T11:00:00Z"));
    }


    @Test
    @DisplayName("사람이 종료일을 둔 연결 작업은 종료일이 지난 뒤 다시 연결해도 다음 시각이 없고, 종료일 안이면 그날까지의 다음 시각이다")
    void reconnectKeepsEndDate() {
        readyNow(owner);
        Task task = connectorTasks().getFirst();
        task.repeatUntil(task.cronExpr(), LocalDate.parse("2027-01-31"), task.nextFireAt());
        tasks.save(task);
        disconnectNow(owner);

        clock.set(Instant.parse("2027-01-05T00:00:00Z"));
        readyNow(owner);
        assertThat(connectorTasks().getFirst().nextFireAt()).isEqualTo(Instant.parse("2027-01-31T11:00:00Z"));

        disconnectNow(owner);
        clock.set(Instant.parse("2027-02-05T00:00:00Z"));
        readyNow(owner);
        assertThat(connectorTasks().getFirst().state()).isEqualTo(TaskState.ACTIVE);
        assertThat(connectorTasks().getFirst().nextFireAt()).isNull();
    }


    @Test
    @DisplayName("사람이 멈춘 작업은 해제와 다시 연결에도 멈춘 채이고, 사람이 지운 작업은 다시 만들지 않는다")
    void keepsHumanPauseAndArchive() {
        readyNow(owner);
        UUID id = connectorTasks().getFirst().publicId();

        taskService.pause(owner, id);
        disconnectNow(owner);
        readyNow(owner);
        assertThat(connectorTasks().getFirst().state()).isEqualTo(TaskState.PAUSED);

        taskService.archive(owner, id);
        readyNow(owner);
        assertThat(connectorTasks()).singleElement().extracting(Task::state).isEqualTo(TaskState.ARCHIVED);
    }


    @Test
    @DisplayName("연결이 멈춘 작업을 사람이 다시 켜면 연결이 멈춘 표시가 지워져, 그 뒤의 해제와 다시 연결을 따른다")
    void humanResumeClearsConnectorPause() {
        readyNow(owner);
        disconnectNow(owner);
        UUID id = connectorTasks().getFirst().publicId();

        taskService.resume(owner, id);
        assertThat(connectorTasks().getFirst().connectorOrigin().pausedAt()).isNull();
        taskService.pause(owner, id);
        readyNow(owner);
        assertThat(connectorTasks().getFirst().state()).isEqualTo(TaskState.PAUSED);
    }


    @Test
    @DisplayName("작업 수가 상한(10개)이면 만들지 않는다")
    void skipsAtTaskLimit() {
        for (int i = 0; i < 10; i++) {
            humanTask("작업 " + i);
        }

        readyNow(owner);

        assertThat(connectorTasks()).isEmpty();
    }


    @Test
    @DisplayName("연결 응답의 상태는 줄이 있으면 그 상태이고, 줄이 없고 상한이면 LIMIT_REACHED, 상한이 아니면 넣지 않는다")
    void statesReportRowOrLimit() {
        assertThat(scheduled.of(owner, BOOK)).isEmpty();
        for (int i = 0; i < 10; i++) {
            humanTask("작업 " + i);
        }
        assertThat(scheduled.of(owner, BOOK))
            .containsExactly(new ScheduledTaskStateView("month-end-review", "말일 지출 리뷰", ScheduledTaskStatusView.LIMIT_REACHED));

        tasks.deleteAll();
        readyNow(owner);
        disconnectNow(owner);
        assertThat(scheduled.of(owner, BOOK)).containsExactly(new ScheduledTaskStateView("month-end-review", "말일 지출 리뷰", ScheduledTaskStatusView.PAUSED));
    }


    @Test
    @DisplayName("같은 연결로 두 알림이 함께 와도 줄은 하나이고, 작업 9개인 사용자에게 선언 둘이 함께 와도 10개를 넘지 않는다")
    void concurrentReadyKeepsOneRowAndLimit() throws Exception {
        connect(owner, true);
        runTogether(() -> scheduled.ready(owner, BOOK), () -> scheduled.ready(owner, BOOK));
        assertThat(connectorTasks()).hasSize(1);

        CurrentUser busy = member(false);
        for (int i = 0; i < 9; i++) {
            humanTask(busy, "작업 " + i);
        }
        declare(REVIEW, WEEKLY);
        connect(busy, true);
        runTogether(() -> scheduled.ready(busy, BOOK), () -> scheduled.ready(busy, BOOK));
        assertThat(tasks.countByOwnerUserIdAndKindAndStateNot(busy.id(), TaskKind.TURN, TaskState.ARCHIVED)).isEqualTo(10);
    }


    @Test
    @DisplayName("매일 돌기는 준비된 연결의 빠진 작업만 만들고, 해제된 연결의 켜진 작업을 멈추며, 평가 사용자와 연결 없는 사용자는 건너뛴다")
    void sweepCreatesMissingAndPausesDisconnected() {
        connect(owner, true);
        CurrentUser gone = member(false);
        CurrentUser evaluation = member(true);
        CurrentUser nothing = member(false);
        connect(evaluation, true);
        readyNow(gone);
        connect(gone, false);

        scheduled.sweep();

        assertThat(connectorTasksOf(owner)).singleElement().extracting(Task::state).isEqualTo(TaskState.ACTIVE);
        assertThat(connectorTasksOf(gone)).singleElement().extracting(Task::state).isEqualTo(TaskState.PAUSED);
        assertThat(connectorTasksOf(evaluation)).isEmpty();
        assertThat(connectorTasksOf(nothing)).isEmpty();
    }


    @Test
    @DisplayName("매일 돌기는 연결이 멈춘 작업을 다시 켜지 않는다. 다시 켜는 것은 연결이 준비된 때뿐이다")
    void sweepDoesNotResume() {
        readyNow(owner);
        disconnectNow(owner);
        // 다시 연결했지만 준비 알림이 오지 않았다
        connect(owner, true);

        scheduled.sweep();

        assertThat(connectorTasks().getFirst().state()).isEqualTo(TaskState.PAUSED);
    }


    @Test
    @DisplayName("해제 목록을 읽은 돌기나 늦게 온 해제 알림은, 그 사이 다시 준비된 연결의 작업을 멈추지 않는다")
    void latePauseKeepsReconnectedTask() {
        readyNow(owner);
        disconnectNow(owner);
        readyNow(owner);

        // 해제 목록을 읽은 뒤 멈추기 전에 다시 연결이 끝난 순서다. 멈추기는 지금 연결 상태를 다시 본다
        scheduled.disconnected(owner, BOOK);

        assertThat(connectorTasks().getFirst().state()).isEqualTo(TaskState.ACTIVE);
        assertThat(connectorTasks().getFirst().connectorOrigin().pausedAt()).isNull();
    }


    @Test
    @DisplayName("늦게 온 준비 알림은, 그 사이 해제된 연결의 멈춘 작업을 다시 켜지 않는다")
    void lateReadyKeepsDisconnectedTaskPaused() {
        readyNow(owner);
        disconnectNow(owner);

        scheduled.ready(owner, BOOK);

        assertThat(connectorTasks().getFirst().state()).isEqualTo(TaskState.PAUSED);
    }


    @Test
    @DisplayName("다시 연결이 켜는 동안 사람이 그 작업을 지우면 지운 상태가 남는다. 켜기가 작업 줄을 잠그고 다시 읽는다")
    void reconnectDoesNotOverwriteConcurrentArchive() throws Exception {
        readyNow(owner);
        disconnectNow(owner);
        connect(owner, true);
        Long id = connectorTasks().getFirst().id();
        CountDownLatch archived = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);

        // 사람의 지움이 작업 줄을 잠그고 바꾼 채 커밋을 미룬다. TaskService.archive 와 같은 잠금이다
        CompletableFuture<Void> human = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
            tasks.findByIdForUpdate(id).orElseThrow().archive(clock.instant());
            tasks.flush();
            archived.countDown();
            awaitQuietly(commit);
        }));
        assertThat(archived.await(10, TimeUnit.SECONDS)).as("지움이 줄을 잠갔다").isTrue();

        CompletableFuture<Void> reconnect = CompletableFuture.runAsync(() -> scheduled.ready(owner, BOOK));
        // 다시 연결이 줄을 읽을 틈을 준다. 잠금으로 읽으면 여기서 기다리고, 잠금 없이 읽으면 지우기 전 값을 읽은 뒤 쓰기에서 기다린다
        assertThatThrownBy(() -> reconnect.get(300, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
        commit.countDown();
        human.get(10, TimeUnit.SECONDS);
        reconnect.get(10, TimeUnit.SECONDS);

        assertThat(connectorTasks()).singleElement().extracting(Task::state).isEqualTo(TaskState.ARCHIVED);
    }


    @Test
    @DisplayName("작업이 없을 때 준비 알림보다 해제가 먼저 끝났으면, 늦게 온 준비 알림은 작업을 만들지 않는다")
    void lateReadyDoesNotCreateForDisconnected() {
        connect(owner, true);
        connect(owner, false);
        scheduled.disconnected(owner, BOOK);

        scheduled.ready(owner, BOOK);

        assertThat(connectorTasks()).isEmpty();
    }


    @Test
    @DisplayName("반복 간격이 최소 간격(15분)보다 짧은 cron 선언은 만들지 않고, 같은 플러그인의 다른 선언은 만든다")
    void skipsDeclarationShorterThanMinInterval() {
        declare(new ConnectorScheduledTask("every-minute", "매분", "매분 한다", "* * * * *", "book"), REVIEW);

        readyNow(owner);

        assertThat(connectorTasks()).singleElement()
            .satisfies(task -> assertThat(task.connectorOrigin().taskKey()).isEqualTo("month-end-review"));
    }


    private void readyNow(CurrentUser user) {
        connect(user, true);
        scheduled.ready(user, BOOK);
    }


    private void disconnectNow(CurrentUser user) {
        connect(user, false);
        scheduled.disconnected(user, BOOK);
    }


    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }


    private void declare(ConnectorScheduledTask... declared) {
        ConnectorManifest base = new ConnectorManifest(BOOK, "검사용 가계부", "",
            List.of(new ConnectorField("token", "BOOK_TOKEN", "토큰", "", true, true, null, null)), "check", "book", 2,
            List.of(new ConnectorTool("check", "READ", "none", null, null)), List.of("book"));
        ConnectorManifest manifest = new ConnectorManifest(base.id(), base.title(), base.description(), base.fields(),
            base.verifyTool(), base.mcpServer(), base.schema(), base.tools(), base.skills(), base.appearance(), false, false, null,
            null, null, null, null, null, null, null, List.of(), List.of(declared));
        when(connector.readCatalog()).thenReturn(List.of(manifest));
    }


    private void connect(CurrentUser user, boolean ready) {
        ConnectorConnection connection = connections.findByUserIdAndConnectorId(user.id(), BOOK)
            .orElseGet(() -> ConnectorConnection.pending(user.id(), BOOK, clock.instant()));
        if (ready) {
            connection.connected(new ConnectionFields(Map.of("family", "a"), Map.of()), clock.instant());
        } else {
            connection.disconnected(clock.instant());
        }
        connections.save(connection);
    }


    private void runTogether(Runnable first, Runnable second) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        CompletableFuture<Void> left = CompletableFuture.runAsync(() -> awaitThen(start, first));
        CompletableFuture<Void> right = CompletableFuture.runAsync(() -> awaitThen(start, second));
        start.countDown();
        left.get(30, TimeUnit.SECONDS);
        right.get(30, TimeUnit.SECONDS);
    }


    private static void awaitThen(CountDownLatch start, Runnable work) {
        try {
            start.await();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
        work.run();
    }


    private List<Task> connectorTasks() {
        return connectorTasksOf(owner);
    }


    private List<Task> connectorTasksOf(CurrentUser user) {
        return tasks.findAll().stream()
            .filter(task -> task.ownerUserId().equals(user.id()) && task.connectorOrigin() != null)
            .toList();
    }


    private void humanTask(String title) {
        humanTask(owner, title);
    }


    private void humanTask(CurrentUser user, String title) {
        Task task = Task.create(user.id(), primaryOf(user), title, "지시", ConversationMode.NEW_PER_RUN, NotifyPolicy.ALWAYS);
        task.reschedule(TriggerType.CRON, "0 9 * * *", null, Instant.parse("2026-12-01T00:00:00Z"));
        task.changeMissedPolicy(MissedPolicy.SKIP);
        tasks.save(task);
    }


    private Long primaryOf(CurrentUser user) {
        return agents.findAll().stream().filter(agent -> user.id().equals(agent.ownerUserId())).findFirst().orElseThrow().id();
    }


    private CurrentUser member(boolean evaluation) {
        String email = "routine-" + UUID.randomUUID() + "@example.com";
        AppUser saved = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        if (evaluation) {
            jdbc.update("UPDATE app_user SET evaluation = TRUE WHERE id = ?", saved.id());
        }
        CurrentUser current = new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
        String code = "rt-" + UUID.randomUUID().toString().substring(0, 8);
        Agent agent = agents.save(Agent.of(code, code, code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, saved.id()));
        primaries.make(current, agent);
        return current;
    }


    private void clean() {
        runs.deleteAll();
        tasks.deleteAll();
        connections.deleteAll();
    }
}
