package com.bifos.assistant.orchestration;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.Instant;
import java.sql.Timestamp;
import java.nio.ByteBuffer;
import com.bifos.assistant.testsupport.ConnectorCatalogTimes;
import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.login.application.LoginScreens;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.approval.application.ConnectorPolicyService;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.dto.ChatTurn;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.application.Subtasks;
import com.bifos.assistant.orchestration.subtask.application.dto.NewSubtask;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.SwitchableLoginJudgeRuns;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 하위 작업 통합 검사의 공통 준비다. 대역 Hermes 는 지시에 든 표지마다 문을 두어 그 실행을 붙잡고, 문을 열면 {@code <표지> 결과} 로 끝난다.
 *
 * <p>MCP 도구를 거치지 않는 검사는 {@link SubtaskScheduler#create} 로 바로 저장한다. 맡긴 답의 실행은 사람 turn 하나로 만든다.
 *
 * <p>마무리한 일은 결과 답을 연다. 깨우기가 꺼진 검사에서는 그 일이 실행 없는 실패 묶음으로 남는다.
 */
abstract class SubtaskTestSupport {

    static final Duration WAIT_LIMIT = Duration.ofSeconds(15);
    /** 백그라운드 결과 전달은 CI에서 작업 완료보다 늦게 끝날 수 있다. */
    private static final Duration RESULT_DELIVERY_WAIT_LIMIT = Duration.ofSeconds(60);
    static final String WORKER = "subtask-worker";
    static final String CHIEF = "subtask-chief";
    /** 일의 결과 답 입력의 머리다({@code WorkResultSource}). */
    static final String RESULT_ANSWER = "맡긴 일이 모두 끝났다";
    /** 앞 결과 단락의 머리다({@code Subtasks.RESULTS_HEADER}). */
    private static final String PREVIOUS_RESULTS = "앞 작업이 끝났다. 아래 결과를 받아 위 일을 한다.";

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ChatService chat;

    @Autowired
    SubtaskScheduler scheduler;

    @Autowired
    Subtasks store;

    @Autowired
    DelegatedSubtaskRepository subtasks;

    @Autowired
    AppUserRepository users;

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
    MemoryRepository memories;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    BrowserTurns turns;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ConnectorPolicyService policies;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    ConnectorBindingRepository bindings;

    @Autowired
    HermesConnectorClient catalog;

    @Autowired
    BrowserLeftTabs leftTabs;

    @Autowired
    LoginScreens loginScreens;

    @Autowired
    SwitchableLoginJudgeRuns judgeRuns;

    /** 표지마다 실행을 붙잡는 문이다. */
    final Map<String, CountDownLatch> gates = new ConcurrentHashMap<>();

    /** 실패로 끝낼 표지다. */
    final Set<String> failing = ConcurrentHashMap.newKeySet();

    CurrentUser dad;
    Agent worker;


    StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUpSubtasks() {
        stub().reset();
        jdbc.update("DELETE FROM connector_action");
        jdbc.update("DELETE FROM user_browser WHERE user_id IN (SELECT id FROM app_user WHERE email = 'subtask-dad@example.com')");
        jdbc.update("DELETE FROM result_delivery");
        subtasks.deleteAll();
        executionEvents.deleteAll();
        executions.deleteAll();
        messages.deleteAll();
        conversations.deleteAll();
        bindings.deleteAll();
        connections.deleteAll();
        agents.deleteAll();
        memories.deleteAll();
        users.deleteAll();
        AppUser user = users.save(AppUser.of("subtask-dad@example.com", "dad", 1L, UserRole.MEMBER));
        dad = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        primaries.make(user, agents.save(agent(CHIEF)));
        worker = agents.save(agent(WORKER));
        answerByMarks();
    }


    @AfterEach
    void releaseGates() {
        gates.values().forEach(CountDownLatch::countDown);
        // 붙잡힌 실행과 자리가 나면 시작할 대기 줄이 끝나기를 기다려 다음 검사의 지우기와 겹치지 않게 한다.
        eventually(
            () -> subtasks.findAll().stream().allMatch(row -> row.status().terminal())
                && executions.findAll().stream().noneMatch(e -> e.status().name().equals("RUNNING")),
            "남은 하위 작업과 실행이 끝난다");
        // 마무리한 일은 커밋 뒤 스레드가 결과 답을 열거나 실패 묶음을 남긴다. 그 쓰기가 다음 검사로 새지 않게 끝나기를 기다린다.
        eventually(
            () -> subtasks.findFinishedWithUndeliveredRuns(Instant.EPOCH).isEmpty()
                && jdbc.queryForObject("SELECT COUNT(*) FROM result_delivery WHERE status = 'DELIVERING'", Long.class) == 0
                && executions.findAll().stream().noneMatch(e -> e.status().name().equals("RUNNING")),
            "마무리한 일의 결과 전달이 끝난다",
            RESULT_DELIVERY_WAIT_LIMIT);
        jdbc.update("DELETE FROM connector_action");
        bindings.deleteAll();
        connections.deleteAll();
    }


    /** 메모 읽기와 승인 없는 메모 쓰기가 있는 플러그인을 맡은 에이전트에 붙인다. */
    void bindNotes() {
        ConnectorCatalogTimes.expire();
        when(catalog.readCatalog()).thenReturn(List.of(new ConnectorManifest("subtask-notes", "검사용 메모", "", List.of(), "list_notes", "notes", 2,
            List.of(new ConnectorTool("list_notes", "READ", "none", null, null), new ConnectorTool("append_note", "WRITE", "none", null, null)))));
        ConnectorConnection connection = ConnectorConnection.pending(dad.id(), "subtask-notes", Instant.now());
        connection.ready(Instant.now());
        ConnectorBinding binding = ConnectorBinding.pending(worker, connections.save(connection), "notes", Instant.now());
        binding.ready(Instant.now());
        bindings.save(binding);
    }


    /** 돌고 있는 그 실행이 메모 플러그인의 도구를 부를 때 서버가 내는 판정이다. */
    ConnectorPolicyAnswer callNotes(Long executionId, String tool) {
        AgentExecution running = executions.findById(executionId).orElseThrow();
        return policies.decide(running.profileName(), running.hermesSessionId(), running.hermesSessionId(), "call-" + UUID.randomUUID(),
            "mcp__notes__" + tool, tool, "{}");
    }


    /** 바깥 서비스를 보기만 하는 실행이다. 쓰기는 할 일로 제안하라고 거절하고 읽기는 그대로 한다. */
    void assertOnlyViews(Long executionId, String what) {
        assertThat(executions.findById(executionId).orElseThrow().viewOnly()).as(what + "의 실행 줄").isTrue();
        ConnectorPolicyAnswer write = callNotes(executionId, "append_note");
        assertThat(write.allowed()).as(what + "의 플러그인 쓰기").isFalse();
        assertThat(write.message()).as(what + "의 거절 글").contains("follow_up_propose", "카드로 제안");
        assertThat(callNotes(executionId, "list_notes").allowed()).as(what + "의 플러그인 읽기").isTrue();
    }


    /**
     * 대역 Hermes 가 지시에 든 표지의 문이 열릴 때까지 기다린 뒤 답한다. 표지가 없으면 바로 답한다. 일의 결과 답은 줄 이름에 표지가 들어 있으므로 표지를 보지 않고
     * 바로 답한다.
     */
    void answerByMarks() {
        stub().willAnswer(command -> {
            if (command.input().contains(RESULT_ANSWER)) {
                return result(command.sessionId(), failing.contains(RESULT_ANSWER) ? "failed" : "completed", "결과 답");
            }
            // 앞 결과 단락에는 앞 줄의 표지가 다시 나온다. 그 표지에 걸리지 않게 지시 부분만 본다.
            String instruction = instructionOf(command.input());
            for (Map.Entry<String, CountDownLatch> gate : gates.entrySet()) {
                if (instruction.contains(gate.getKey())) {
                    await(gate.getValue());
                    String status = failing.contains(gate.getKey()) ? "failed" : "completed";
                    return result(command.sessionId(), status, gate.getKey() + " 결과");
                }
            }
            return result(command.sessionId(), "completed", "다른 답");
        });
    }


    /** 입력에서 앞 결과 단락({@code Subtasks.RESULTS_HEADER}) 앞의 지시 부분이다. */
    static String instructionOf(String input) {
        int results = input.indexOf(PREVIOUS_RESULTS);
        return results < 0 ? input : input.substring(0, results);
    }


    /** 표지에 문을 달고 그 표지를 돌려준다. */
    String held(String mark) {
        gates.put(mark, new CountDownLatch(1));
        return mark;
    }


    void release(String mark) {
        gates.get(mark).countDown();
    }


    /** 사람 turn 하나를 돌려 맡긴 답의 실행으로 쓴다. */
    AgentExecution originTurn() {
        ChatTurn turn = chat.send(dad, null, "맡길 일을 정한다", CHIEF);
        return executions.findById(turn.executionId()).orElseThrow();
    }


    NewSubtask step(String mark, Integer... after) {
        return new NewSubtask(mark + " 이름", worker.id(), mark + " 를 한다", List.of(after));
    }


    Long create(AgentExecution origin, NewSubtask... steps) {
        return scheduler.create(
            dad.id(), origin.conversationId(), origin.id(), null, "create-" + UUID.randomUUID(), List.of(steps));
    }


    List<SubtaskStatus> statuses(Long workId) {
        return subtasks.findByWorkIdOrderBySeqAsc(workId).stream().map(DelegatedSubtask::status).toList();
    }


    DelegatedSubtask row(Long workId, int seq) {
        return subtasks.findByWorkIdOrderBySeqAsc(workId).get(seq);
    }


    /** 그 표지의 지시가 대역 Hermes 에 제출됐다. 일의 결과 답은 줄 이름에 표지가 들어 있어 세지 않는다. */
    boolean submitted(String mark) {
        return stub().received().stream()
            .anyMatch(command -> instructionOf(command.input()).contains(mark) && !command.input().contains(RESULT_ANSWER));
    }


    static void eventually(BooleanSupplier condition, String what) {
        eventually(condition, what, WAIT_LIMIT);
    }


    private static void eventually(BooleanSupplier condition, String what, Duration limit) {
        long deadline = System.nanoTime() + limit.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError(limit + " 안에 이루어지지 않았다: " + what);
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(ex);
            }
        }
    }


    static void await(CountDownLatch latch) {
        try {
            if (!latch.await(WAIT_LIMIT.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new IllegalStateException("기다린 신호가 " + WAIT_LIMIT + " 안에 오지 않았다");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }


    private Agent agent(String code) {
        return Agent.of(
            code,
            code,
            code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            dad.id());
    }


    /** 실제 Hermes 처럼 보낸 session 을 그대로 돌려준다. 압축으로 session 이 바뀌는 경우는 그 검사가 따로 답을 정한다. */
    static HermesRunResult result(String sessionId, String status, String output) {
        return HermesRunResult.of("run-" + UUID.randomUUID(), sessionId, status, output, "model", "provider", TokenUsage.empty());
    }


    /** 판정 경로가 남기는 모양의 넘기기나 승인 줄을 넣는다. 공개 번호를 돌려준다. */
    UUID insertAction(Long executionId, Long conversationId, String status, String need, Instant closedAt, String outcome) {
        UUID publicId = UUID.randomUUID();
        jdbc.update(
            "INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision,"
                + " passed, status, origin_execution_id, conversation_id, dedupe_key, args_sha256, created_at, expires_at,"
                + " handoff_need, handoff_at, handoff_closed_at, handoff_outcome)"
                + " VALUES (?, ?, ?, ?, ?, ?, 'READ', 'ALLOWED', TRUE, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            bytes(publicId), dad.id(), worker.id(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_LOGIN,
            ControlPlaneActions.hermesTool(ControlPlaneActions.BROWSER_LOGIN), status, executionId, conversationId,
            UUID.randomUUID().toString(), "0".repeat(64), Timestamp.from(Instant.now()), Timestamp.from(Instant.now().plusSeconds(600)),
            need, need == null ? null : Timestamp.from(Instant.now()), closedAt == null ? null : Timestamp.from(closedAt), outcome);
        return publicId;
    }


    /** 사람이 그 카드의 로그인을 마쳤다. 비서가 보던 탭이 열려 있고 로그인된 화면이라, 마침 단추가 그 화면을 새로 판단해 끝으로 본다. */
    void loggedIn(UUID handoff) {
        jdbc.update("UPDATE connector_action SET handoff_tab = 'TAB1' WHERE public_id = ?", (Object)bytes(handoff));
        doReturn(false).when(leftTabs).gone(any(), anyString(), any());
        doReturn(Optional.of(new LoginScreenDigest("https://example.com/my", "내 정보", 1,
            List.of(new LoginScreenDigest.Text(0, "로그아웃")), List.of(), List.of()))).when(loginScreens).digest(any(), anyString());
        judgeRuns.answer("{\"login\": false, \"done\": true}");
    }


    static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }


    /** 그 일의 브라우저가 자리를 받아 한 시간 전부터 켜져 있다. 켠 뒤에 생긴 넘기기 카드가 사람 차지를 만든다(browser-lock 설계의 「주인 판정」). */
    protected void runningBrowser(BrowserKey work) {
        assertThat(turns.request(work, BrowserTurnKeys.subtaskId(work.work()).isPresent()).granted()).isTrue();
        Timestamp started = Timestamp.from(Instant.now().minus(Duration.ofHours(1)));
        jdbc.update("UPDATE user_browser SET status = 'RUNNING', container_id = 'seat-test', last_active_at = ?, started_at = ? WHERE user_id = ? AND work_key = ?",
            started, started, work.userId(), work.work());
    }
}
