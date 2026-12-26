package com.bifos.assistant.connector.handoff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskStop;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.connector.handoff.application.dto.TaskStopResult;
import com.bifos.assistant.connector.handoff.application.dto.TaskStopView;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.delegation.application.dto.DelegationResult;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ChatResponseContract;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 맡긴 일 카드의 그만두기를 본다(docs/features/chat/single-chat-ui/design.md 의 「그만두기(PR4)」, spec REQ9).
 *
 * <p>멈추는 사례는 가짜 Hermes 로 실제 위임을 돌리고, 나머지 상태는 판정 경로가 남기는 모양의 줄을 직접 넣는다.
 */
@BackendIntegrationTest
class DelegatedTaskStopTest {
    private static final String CHIEF = "task-stop-chief";
    private static final String WORKER = "task-stop-worker";
    private static final String EMAIL = "task-stop@example.com";
    private static final String OTHER_EMAIL = "task-stop-other@example.com";
    private static final String TITLE = "그만두기 대화";
    private static final String JWT_SECRET = "test-secret-test-secret-test-secret-test-secret";

    @Autowired
    DelegatedTaskStop stops;

    @Autowired
    DelegatedTaskCards cards;

    @Autowired
    AgentDelegationService delegations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    TurnCancellation turns;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock clock;

    @LocalServerPort
    int port;

    private AppUser owner;
    private Agent worker;
    private Conversation conversation;
    private AgentExecution origin;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
        stub().reset();
        cleanup();
        owner = users.save(AppUser.of(EMAIL, "주인", 1L, UserRole.MEMBER));
        worker = agents.save(Agent.of(WORKER, "쇼핑 담당", WORKER, "http://agent-runtime.test/p/" + WORKER, CostMode.API,
            CredentialScope.DEDICATED, AgentVisibility.PRIVATE, owner.id()));
        conversation = conversations.save(Conversation.startedBy(owner.id(), TITLE, worker.id(), clock.instant()));
        origin = turn(conversation, clock.instant().minusSeconds(120));
    }


    @AfterEach
    void tearDown() {
        stub().reset();
        cleanup();
    }


    @Test
    @DisplayName("진행 중 맡김을 그만두면 그 실행과 손자가 멈추고, 승인은 task_stopped 로 거절되며 넘기기가 닫혀 카드가 그만둠이 된다")
    void stopsDelegationAndClosesItsApprovalAndHandoff() throws Exception {
        CountDownLatch awaiting = holdUntilStopped();
        AgentExecution shopping = delegate("운동화 찾기");
        await(awaiting);
        AgentExecution grandchild = detached(shopping);
        UUID approval = action(shopping, "PENDING", null);
        UUID handoff = action(shopping, null, "LOGIN");
        assertThat(onlyCard().state()).isEqualTo(TaskCardState.NEEDS_ACTION);

        TaskStopView view = stops.stop(user(), conversation.id(), shopping.id());

        assertThat(view.result()).isEqualTo(TaskStopResult.STOPPED);
        assertThat(awaitFinished(shopping.id()).status()).isEqualTo(ExecutionStatus.CANCELLED);
        assertThat(stub().stopped()).contains(grandchild.hermesRunId());
        // 이 서버가 돌리지 않는 손자는 Hermes 에 중지만 간다. 기동 정리가 Hermes 에 물어 CANCELLED 로 적는 것을 대신한다.
        jdbc.update("UPDATE agent_execution SET status = 'CANCELLED', finished_at = ? WHERE id = ?", Timestamp.from(clock.instant()),
            grandchild.id());
        assertThat(jdbc.queryForMap("SELECT status, error_code FROM connector_action WHERE public_id = ?", bytes(approval)))
            .containsEntry("STATUS", "REJECTED").containsEntry("ERROR_CODE", "task_stopped");
        assertThat(jdbc.queryForObject("SELECT handoff_outcome FROM connector_action WHERE public_id = ?", String.class, bytes(handoff)))
            .isEqualTo("STOPPED");
        TaskCardView card = onlyCard();
        assertThat(card.state()).isEqualTo(TaskCardState.STOPPED);
        assertThat(card.approvalIds()).containsExactly(approval);
        assertThat(executions.findUndeliveredResults(conversation.id())).extracting(AgentExecution::id).doesNotContain(shopping.id());
    }


    @Test
    @DisplayName("같은 turn 이 둘을 맡긴 뒤 하나를 그만두면 다른 하나는 끝까지 돌고 결과 전달 대상이 된다")
    void stopsOnlyThatCard() throws Exception {
        CountDownLatch awaiting = holdUntilStopped();
        AgentExecution stopped = delegate("운동화 찾기");
        AgentExecution other = delegate("가방 찾기");
        await(awaiting);
        clock.advance(Duration.ofMinutes(1));

        assertThat(stops.stop(user(), conversation.id(), stopped.id()).result()).isEqualTo(TaskStopResult.STOPPED);

        assertThat(awaitFinished(stopped.id()).status()).isEqualTo(ExecutionStatus.CANCELLED);
        assertThat(awaitFinished(other.id()).status()).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(executions.findUndeliveredResults(conversation.id())).extracting(AgentExecution::id)
            .contains(other.id()).doesNotContain(stopped.id());
    }


    @Test
    @DisplayName("두 창이 함께 그만두면 앞 요청이 멈추는 동안 뒤 요청은 이미 끝났다는 답이고 Hermes 중지는 한 번만 간다")
    void concurrentStopsStopOnce() throws Exception {
        CountDownLatch stopSeen = new CountDownLatch(1);
        CountDownLatch letGo = new CountDownLatch(1);
        CountDownLatch awaiting = new CountDownLatch(1);
        stub().willAnswer(command -> completed(command, "답"));
        stub().onStop(runId -> {
            stopSeen.countDown();
            await(letGo);
        });
        stub().beforeAwait(() -> {
            awaiting.countDown();
            await(letGo);
        });
        AgentExecution shopping = delegate("운동화 찾기");
        await(awaiting);
        clock.advance(Duration.ofMinutes(1));

        CompletableFuture<TaskStopView> first = CompletableFuture.supplyAsync(
            () -> stops.stop(user(), conversation.id(), shopping.id()));
        assertThat(stopSeen.await(10, TimeUnit.SECONDS)).isTrue();
        TaskStopView second = stops.stop(user(), conversation.id(), shopping.id());
        letGo.countDown();

        assertThat(second.result()).isEqualTo(TaskStopResult.ALREADY_ENDED);
        assertThat(first.get(15, TimeUnit.SECONDS).result()).isEqualTo(TaskStopResult.STOPPED);
        assertThat(stub().stopped()).hasSize(1);
        assertThat(awaitFinished(shopping.id()).status()).isEqualTo(ExecutionStatus.CANCELLED);
    }


    @Test
    @DisplayName("맡긴 실행이 먼저 끝나고 그 손자만 돌면 그만두기가 손자를 멈추고 카드가 그만둠이 된다")
    void stopsRunningGrandchildOfFinishedDelegation() throws Exception {
        AgentExecution shopping = finished(row(origin, ExecutionStatus.RUNNING, clock.instant().minusSeconds(100)));
        CountDownLatch awaiting = holdUntilStopped();
        AgentExecution grandchild = delegateFrom(shopping, "가격 비교");
        await(awaiting);
        assertThat(onlyCard().state()).isEqualTo(TaskCardState.RUNNING);

        assertThat(stops.stop(user(), conversation.id(), shopping.id()).result()).isEqualTo(TaskStopResult.STOPPED);

        assertThat(awaitFinished(grandchild.id()).status()).isEqualTo(ExecutionStatus.CANCELLED);
        assertThat(onlyCard().state()).isEqualTo(TaskCardState.STOPPED);
    }


    @Test
    @DisplayName("실행은 끝났고 기다리는 승인만 남은 카드를 그만두면 승인이 거절되고 카드가 끝남이 아니라 그만둠으로 남는다")
    void approvalOnlyCardStaysStopped() {
        AgentExecution shopping = finished(row(origin, ExecutionStatus.RUNNING, clock.instant().minusSeconds(100)));
        UUID approval = action(shopping, "PENDING", null);

        TaskStopView view = stops.stop(user(), conversation.id(), shopping.id());

        assertThat(view.result()).isEqualTo(TaskStopResult.STOPPED);
        assertThat(status(approval)).isEqualTo("REJECTED");
        assertThat(view.card().state()).isEqualTo(TaskCardState.STOPPED);
        assertThat(onlyCard().state()).isEqualTo(TaskCardState.STOPPED);
    }


    @Test
    @DisplayName("승인한 실행이 도는 카드는 마무리하는 중이라는 답이고 승인, 넘기기, 실행이 그대로다")
    void approvedRunningChangesNothing() {
        AgentExecution shopping = row(origin, ExecutionStatus.RUNNING, clock.instant().minusSeconds(100));
        UUID executing = action(shopping, "EXECUTING", null);
        UUID pending = action(shopping, "PENDING", null);
        UUID handoff = action(shopping, null, "LOGIN");

        assertThat(stops.stop(user(), conversation.id(), shopping.id()).result()).isEqualTo(TaskStopResult.APPROVED_RUNNING);

        assertThat(status(executing)).isEqualTo("EXECUTING");
        assertThat(status(pending)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT handoff_closed_at FROM connector_action WHERE public_id = ?", Timestamp.class, bytes(handoff)))
            .isNull();
        assertThat(executions.findById(shopping.id()).orElseThrow().status()).isEqualTo(ExecutionStatus.RUNNING);
    }


    @Test
    @DisplayName("승인한 주문서 채우기가 사람을 기다리면 그 승인은 그대로 두고 넘기기만 닫는다")
    void waitingApprovalKeepsRow() {
        AgentExecution shopping = finished(row(origin, ExecutionStatus.RUNNING, clock.instant().minusSeconds(100)));
        UUID waiting = action(shopping, "WAITING", "PAYMENT");

        assertThat(stops.stop(user(), conversation.id(), shopping.id()).result()).isEqualTo(TaskStopResult.STOPPED);

        assertThat(status(waiting)).isEqualTo("WAITING");
        assertThat(jdbc.queryForObject("SELECT handoff_outcome FROM connector_action WHERE public_id = ?", String.class, bytes(waiting)))
            .isEqualTo("STOPPED");
        assertThat(onlyCard().state()).isEqualTo(TaskCardState.STOPPED);
    }


    @Test
    @DisplayName("끝난 카드는 이미 끝났다는 답과 그 카드를 돌려준다")
    void endedCard() {
        AgentExecution shopping = finished(row(origin, ExecutionStatus.RUNNING, clock.instant().minusSeconds(100)));

        TaskStopView view = stops.stop(user(), conversation.id(), shopping.id());

        assertThat(view.result()).isEqualTo(TaskStopResult.ALREADY_ENDED);
        assertThat(view.card().taskId()).isEqualTo(shopping.id());
        assertThat(view.card().state()).isEqualTo(TaskCardState.SUCCEEDED);
    }


    @Test
    @DisplayName("비서가 바로 부른 넘기기의 카드는 넘기기만 닫고 그 turn 을 멈추지 않으며, 다시 부르면 바꿀 것이 없어 이미 끝났다는 답이다")
    void rootCardClosesHandoffOnly() {
        UUID handoff = action(origin, null, "LOGIN");

        assertThat(stops.stop(user(), conversation.id(), origin.id()).result()).isEqualTo(TaskStopResult.STOPPED);

        assertThat(jdbc.queryForObject("SELECT handoff_outcome FROM connector_action WHERE public_id = ?", String.class, bytes(handoff)))
            .isEqualTo("STOPPED");
        assertThat(executions.findById(origin.id()).orElseThrow().status()).isEqualTo(ExecutionStatus.RUNNING);
        assertThat(stops.stop(user(), conversation.id(), origin.id()).result()).isEqualTo(TaskStopResult.ALREADY_ENDED);
    }


    @Test
    @DisplayName("「다 했어요」 로 이어 간 turn 이 도는 카드를 그만두면 그 turn 을 중지 단추와 같은 길로 멈춘다")
    void stopsContinuedTurn() {
        Instant closedAt = clock.instant().minusSeconds(60);
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED', finished_at = ? WHERE id = ?", Timestamp.from(closedAt), origin.id());
        AgentExecution shopping = finished(row(origin, ExecutionStatus.RUNNING, clock.instant().minusSeconds(110)));
        closedAction(shopping, "LOGIN", closedAt, "DONE");
        AgentExecution continued = turn(conversation, closedAt.plusSeconds(1));
        String runId = "run-continued-" + UUID.randomUUID();
        TurnHandle handle = turns.open(owner.id(), conversation.id());
        try {
            turns.rekey(handle, continued.id());
            turns.trackRootRun(continued.id(), worker.runtimeTarget(), runId);
            assertThat(onlyCard().state()).isEqualTo(TaskCardState.RUNNING);

            assertThat(stops.stop(user(), conversation.id(), shopping.id()).result()).isEqualTo(TaskStopResult.STOPPED);

            assertThat(turns.isCancelled(continued.id())).isTrue();
            assertThat(stub().stopped()).contains(runId);
        } finally {
            turns.close(handle);
        }
    }


    @Test
    @DisplayName("다른 대화의 카드 번호와 다른 사용자의 카드 번호는 없는 대화와 같은 답이다")
    void otherCardsAreNotFound() {
        Conversation elsewhere = conversations.save(Conversation.startedBy(owner.id(), TITLE, worker.id(), clock.instant()));
        AgentExecution there = row(turn(elsewhere, clock.instant().minusSeconds(100)), ExecutionStatus.RUNNING, clock.instant().minusSeconds(90));
        AppUser other = users.save(AppUser.of(OTHER_EMAIL, "남", 1L, UserRole.MEMBER));
        AgentExecution theirs = executions.save(AgentExecution.builder()
            .userId(other.id())
            .conversationId(conversation.id())
            .agentId(worker.id())
            .profileName(WORKER)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(clock.instant().minusSeconds(90))
            .build());

        assertThatThrownBy(() -> stops.stop(user(), conversation.id(), there.id()))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        assertThatThrownBy(() -> stops.stop(user(), conversation.id(), theirs.id()))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
    }


    @Test
    @DisplayName("그만두기 경로는 주인의 토큰으로 부르면 답과 다시 읽은 카드를 JSON 으로 준다")
    void stopOverHttp() throws Exception {
        AgentExecution shopping = finished(row(origin, ExecutionStatus.RUNNING, clock.instant().minusSeconds(100)));
        action(shopping, null, "LOGIN");

        HttpResponse<String> response = ChatResponseContract.check(HttpClient.newHttpClient().send(HttpRequest.newBuilder(
            URI.create("http://localhost:" + port + "/api/v1/chat/conversations/" + conversation.publicId() + "/tasks/" + shopping.id() + "/stop"))
            .header("Authorization", "Bearer " + jwt())
            .POST(HttpRequest.BodyPublishers.noBody())
            .build(), HttpResponse.BodyHandlers.ofString()));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"result\":\"STOPPED\"").contains("\"taskId\":" + shopping.id())
            .contains("\"state\":\"STOPPED\"");
    }


    /** 그 대화에서 도는 turn 의 루트 실행이다. */
    private AgentExecution turn(Conversation in, Instant startedAt) {
        String session = "fos-" + UUID.randomUUID();
        return executions.save(AgentExecution.builder()
            .userId(owner.id())
            .conversationId(in.id())
            .profileName(CHIEF)
            .hermesSessionId(session)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(startedAt)
            .build());
    }


    /** 이 서버가 돌리지 않는, run 번호가 있는 도는 위임 줄이다. 서버가 다시 뜬 뒤 남은 실행과 같다. */
    private AgentExecution detached(AgentExecution parent) {
        return executions.save(AgentExecution.builder()
            .userId(owner.id())
            .conversationId(conversation.id())
            .agentId(worker.id())
            .parentExecutionId(parent.id())
            .rootExecutionId(parent.treeRootId())
            .delegationKey("task-stop-" + UUID.randomUUID())
            .profileName(WORKER)
            .hermesRunId("run-detached-" + UUID.randomUUID())
            .costMode(CostMode.API)
            .status(ExecutionStatus.RUNNING)
            .startedAt(clock.instant())
            .build());
    }


    /** 판정 경로를 거치지 않고 넣은 맡긴 실행 줄이다. */
    private AgentExecution row(AgentExecution parent, ExecutionStatus status, Instant startedAt) {
        return executions.save(AgentExecution.builder()
            .userId(owner.id())
            .conversationId(parent.conversationId())
            .agentId(worker.id())
            .parentExecutionId(parent.id())
            .rootExecutionId(parent.treeRootId())
            .delegationKey("task-stop-" + UUID.randomUUID())
            .profileName(WORKER)
            .costMode(CostMode.SUBSCRIPTION)
            .status(status)
            .startedAt(startedAt)
            .build());
    }


    private AgentExecution finished(AgentExecution execution) {
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED', finished_at = ? WHERE id = ?",
            Timestamp.from(execution.startedAt().plusSeconds(40)), execution.id());
        return executions.findById(execution.id()).orElseThrow();
    }


    private AgentExecution delegate(String task) {
        return delegateFrom(origin, task);
    }


    private AgentExecution delegateFrom(AgentExecution from, String task) {
        String root = origin.hermesSessionId();
        DelegationResult result = delegations.delegate(
            user(), from, DelegationKey.of(CHIEF, root, root, "call_" + UUID.randomUUID()), WORKER, task, null);
        assertThat(result.accepted()).as("결과: %s", result).isTrue();
        return executions.findById(result.executionId()).orElseThrow();
    }


    /** 완료를 기다리는 자리에서 중지가 올 때까지 멈춰 둔다. 오지 않아도 10초 뒤에는 이어진다. */
    private CountDownLatch holdUntilStopped() {
        CountDownLatch awaiting = new CountDownLatch(1);
        CountDownLatch stopReceived = new CountDownLatch(1);
        stub().willAnswer(command -> completed(command, "답"));
        stub().onStop(runId -> stopReceived.countDown());
        stub().beforeAwait(() -> {
            awaiting.countDown();
            await(stopReceived);
        });
        return awaiting;
    }


    private AgentExecution awaitFinished(Long executionId) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (true) {
            AgentExecution execution = executions.findById(executionId).orElseThrow();
            if (execution.status() != ExecutionStatus.RUNNING) {
                return execution;
            }
            if (System.nanoTime() > deadline) {
                throw new AssertionError("실행이 15초 안에 끝나지 않았다 executionId=" + executionId);
            }
            Thread.sleep(20);
        }
    }


    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }


    private static HermesRunResult completed(HermesRunCommand command, String output) {
        return HermesRunResult.of("run-" + UUID.randomUUID(), command.sessionId(), "completed", output, "example-model",
            "example-provider", new TokenUsage(3L, 0L, 2L, 5L));
    }


    private TaskCardView onlyCard() {
        List<TaskCardView> found = cards.cards(user(), conversation.id()).cards();
        assertThat(found).hasSize(1);
        return found.getFirst();
    }


    private String status(UUID actionId) {
        return jdbc.queryForObject("SELECT status FROM connector_action WHERE public_id = ?", String.class, bytes(actionId));
    }


    /** 판정 경로가 남기는 모양의 열린 줄이다. 승인 줄이면 상태가, 넘기기면 단계가 찬다. */
    private UUID action(AgentExecution origin, String status, String need) {
        return insertAction(origin, status, need, null, null);
    }


    private void closedAction(AgentExecution origin, String need, Instant closedAt, String outcome) {
        insertAction(origin, null, need, closedAt, outcome);
    }


    private UUID insertAction(AgentExecution origin, String status, String need, Instant closedAt, String outcome) {
        UUID publicId = UUID.randomUUID();
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision,"
                + " passed, status, origin_execution_id, conversation_id, dedupe_key, args_sha256, created_at, expires_at,"
                + " handoff_need, handoff_at, handoff_closed_at, handoff_outcome)"
                + " VALUES (?, ?, ?, 'naver-shopping', 'search_products', 'mcp__naver_shopping__search_products', 'READ',"
                + " 'ALLOWED', TRUE, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            bytes(publicId), owner.id(), worker.id(), status, origin.id(), origin.conversationId(), UUID.randomUUID().toString(),
            "0".repeat(64), Timestamp.from(origin.startedAt()), Timestamp.from(clock.instant().plusSeconds(600)), need,
            need == null ? null : Timestamp.from(origin.startedAt()), closedAt == null ? null : Timestamp.from(closedAt), outcome);
        return publicId;
    }


    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }


    private CurrentUser user() {
        return new CurrentUser(owner.id(), owner.email(), "주인", 1L, UserRole.MEMBER);
    }


    private String jwt() {
        Instant now = Instant.now();
        return Jwts.builder()
            .subject(EMAIL)
            .claim("name", "주인")
            .issuedAt(Date.from(now))
            .expiration(Date.from(now.plusSeconds(600)))
            .signWith(Keys.hmacShaKeyFor(JWT_SECRET.getBytes(StandardCharsets.UTF_8)))
            .compact();
    }


    private void cleanup() {
        jdbc.update("DELETE FROM connector_action WHERE user_id IN (SELECT id FROM app_user WHERE email IN (?, ?))", EMAIL, OTHER_EMAIL);
        for (String profile : List.of(CHIEF, WORKER)) {
            jdbc.update("DELETE FROM execution_event WHERE execution_id IN (SELECT id FROM agent_execution WHERE profile_name = ?)", profile);
            jdbc.update("DELETE FROM agent_execution WHERE profile_name = ?", profile);
        }
        jdbc.update("DELETE FROM conversation WHERE title = ?", TITLE);
        agents.findByCode(WORKER).ifPresent(agents::delete);
        jdbc.update("DELETE FROM app_user WHERE email IN (?, ?)", EMAIL, OTHER_EMAIL);
    }
}
