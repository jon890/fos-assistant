package com.bifos.assistant.mcp;

import com.bifos.assistant.testsupport.McpInvalidParams;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.mcp.infra.AgentTokenRepository;
import com.bifos.assistant.orchestration.application.WorkViews;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.mcp.application.McpReportTool;
import com.bifos.assistant.orchestration.domain.SubtaskReport;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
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
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 맡은 에이전트의 결과 보고 도구 {@code agent_report} 를 실제 {@code /mcp} 경계에서 고정한다(docs/features/agent/multi-task-card/design.md 의
 * 「맡은 에이전트의 결과 보고(PR2)」, 스펙 REQ11, REQ12).
 *
 * <p>하위 작업 실행은 대역 Hermes 가 붙잡아 두고, 그 실행의 session 으로 도구를 부른다. 그래서 보고는 실제 호출자 해석을 거쳐 지금 실행으로 저장된다.
 */
@BackendIntegrationTest
class McpReportToolTest {
    private static final String SHARED = "report-shared";
    private static final String TARGET_CODE = "report-target";
    private static final String TARGET_PROFILE = "profile-of-" + TARGET_CODE;
    private static final String JWT_SECRET = "test-secret-test-secret-test-secret-test-secret";

    @LocalServerPort
    int port;

    @Autowired
    TrackingBackgroundTasks background;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AgentTokenRepository tokenRepository;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    DelegatedSubtaskRepository subtasks;

    @Autowired
    WorkViews views;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private final CountDownLatch release = new CountDownLatch(1);
    private AppUser user;
    private String sharedToken;
    private String targetToken;


    @BeforeEach
    void setUp() {
        stub().reset();
        stub().willAnswer(McpReportToolTest::completed);
        stub().beforeAwait(() -> {
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
        jdbc.update("DELETE FROM delegated_subtask");
        jdbc.update("DELETE FROM hermes_session_binding");
        McpCallSigner.clearRuns(jdbc, List.of(SHARED, TARGET_PROFILE));
        agents.findByCode(TARGET_CODE).ifPresent(agents::delete);
        tokenRepository.deleteAll();
        users.deleteAll();
        user = users.save(AppUser.of("report-a@example.com", "가", 1L, UserRole.MEMBER));
        sharedToken = tokens.issue(SHARED, "shared").rawToken();
        targetToken = tokens.issue(TARGET_PROFILE, "target").rawToken();
        agents.save(Agent.of(TARGET_CODE, "커리어", TARGET_PROFILE, "http://agent-runtime.test/p/" + TARGET_CODE,
            CostMode.API, CredentialScope.DEDICATED, AgentVisibility.GROUP, user.id()));
    }


    @AfterEach
    void releaseHeldRuns() throws Exception {
        release.countDown();
        awaitTrue(() -> executions.findAll().stream().noneMatch(row -> row.status() == ExecutionStatus.RUNNING && row.subtaskId() != null),
            "도는 하위 작업 실행이 끝났다");
        // 실행 줄이 끝난 뒤에도 저장이 이어진다. 그 작업까지 끝난 뒤에 지워야 교착이 나지 않는다
        background.awaitIdle(Duration.ofSeconds(30));
        // 그룹에 공개한 에이전트라 남으면 모두에게 보인다. 이름이 같은 에이전트에 스킬을 맡기는 다른 검사가 실패한다
        jdbc.update("DELETE FROM delegated_subtask");
        jdbc.update("DELETE FROM hermes_session_binding");
        agents.findByCode(TARGET_CODE).ifPresent(agents::delete);
    }


    @Test
    @DisplayName("하위 작업 자신의 실행이 부르면 가린 보고가 저장되고 다시 부르면 새 보고로 바뀐다")
    void subtaskRunSavesReportAndReplacesIt() throws Exception {
        DelegatedSubtask line = runningLine();
        ObjectNode arguments = json.createObjectNode().put("kind", "profile").put("basis", "원고 v2")
            .put("summary", "헤드라인을 원고대로 바꿨어요");
        arguments.set("fields", json.createArrayNode()
            .add(json.createObjectNode().put("name", "헤드라인").put("before", "옛 헤드라인").put("after", "새 헤드라인").put("state", "applied"))
            .add(json.createObjectNode().put("name", "연락처").put("after", "dad.kim@example.com").put("state", "applied"))
            .add(json.createObjectNode().put("name", "소개").put("state", "waiting").put("wait_label", "저장 기다림")));
        arguments.set("view", json.createObjectNode().put("site", "LinkedIn").put("url", "https://www.linkedin.com/in/me"));

        JsonNode saved = result(call("agent_report", arguments, targetToken, line.runtimeSessionId(), line.runtimeSessionId()));

        SubtaskReport report = views.report(subtasks.findById(line.id()).orElseThrow()).orElseThrow();
        assertThat(saved.path("saved").asBoolean()).isTrue();
        assertThat(report.kind()).isEqualTo("profile");
        assertThat(report.fields()).extracting(SubtaskReport.Field::name).containsExactly("헤드라인", "연락처", "소개");
        assertThat(report.fields().get(1).sensitive()).isTrue();
        assertThat(report.fields().get(1).after()).isNull();
        assertThat(report.view()).isEqualTo(new SubtaskReport.Link("LinkedIn", "https://www.linkedin.com/in/me"));
        assertThat(report.executionId()).isEqualTo(line.currentExecutionId());

        result(call("agent_report", json.createObjectNode().put("summary", "소개까지 저장했어요"), targetToken,
            line.runtimeSessionId(), line.runtimeSessionId()));

        assertThat(views.report(subtasks.findById(line.id()).orElseThrow()).orElseThrow().summary()).isEqualTo("소개까지 저장했어요");
    }


    @Test
    @DisplayName("등록하지 못했다고 보고하면 이유를 받은 두 번째 실행이 성공해 하위 작업을 마친다")
    void retriesUnachievedTaskAfterSuccessfulRun() throws Exception {
        DelegatedSubtask line = runningLine();
        ObjectNode arguments = json.createObjectNode().put("summary", "첨부를 읽지 못해 등록하지 않았어요").put("achieved", false);
        result(call("agent_report", arguments, targetToken, line.runtimeSessionId(), line.runtimeSessionId()));
        release.countDown();

        awaitTrue(() -> subtasks.findById(line.id()).orElseThrow().status().terminal(), "하위 작업이 끝난다");
        assertThat(executions.findById(line.currentExecutionId()).orElseThrow().status()).isEqualTo(ExecutionStatus.SUCCEEDED);
        DelegatedSubtask retried = subtasks.findById(line.id()).orElseThrow();
        assertThat(retried.retryCount()).isEqualTo(1);
        assertThat(retried.currentExecutionId()).isNotEqualTo(line.currentExecutionId());
        assertThat(retried.status()).isEqualTo(SubtaskStatus.SUCCEEDED);
        assertThat(stub().received()).anySatisfy(command -> {
            assertThat(command.sessionId()).isEqualTo(line.runtimeSessionId());
            assertThat(command.input()).contains("첨부를 읽지 못해 등록하지 않았어요");
        });
    }


    @Test
    @DisplayName("site_blocked 를 true 로 보고하면 다시 실행하지 않고 실패로 끝낸다")
    void siteBlockedReportEndsWithoutRetry() throws Exception {
        DelegatedSubtask line = runningLine();
        ObjectNode arguments = json.createObjectNode().put("summary", "사용 권한이 없다는 화면만 나왔어요").put("achieved", false).put("site_blocked", true);
        result(call("agent_report", arguments, targetToken, line.runtimeSessionId(), line.runtimeSessionId()));
        release.countDown();

        awaitTrue(() -> subtasks.findById(line.id()).orElseThrow().status().terminal(), "하위 작업이 끝난다");
        DelegatedSubtask ended = subtasks.findById(line.id()).orElseThrow();
        assertThat(ended.status()).isEqualTo(SubtaskStatus.FAILED);
        assertThat(ended.retryCount()).isZero();
        assertThat(ended.currentExecutionId()).isEqualTo(line.currentExecutionId());
    }


    @Test
    @DisplayName("connection_not_needed 를 true 로 보고하면 연결 카드를 닫고 하위 작업을 끝내며, 불리언이 아니면 인자 오류이고 카드는 그대로다")
    void connectionNotNeededClosesCard() throws Exception {
        DelegatedSubtask line = runningLine();
        jdbc.update("INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision, passed,"
            + " origin_execution_id, conversation_id, dedupe_key, args_sha256, created_at, handoff_need, handoff_at)"
            + " VALUES (?, ?, ?, 'demo-notes', 'list_notes', 'mcp__demo_notes__list_notes', 'READ', 'ALLOWED', TRUE, ?, ?, ?, ?, ?, 'CONNECTION', ?)",
            UUID.randomUUID().toString().substring(0, 16).getBytes(StandardCharsets.UTF_8), user.id(), line.agentId(), line.currentExecutionId(),
            line.conversationId(), UUID.randomUUID().toString(), "0".repeat(64), Timestamp.from(Instant.now()), Timestamp.from(Instant.now()));
        String open = "SELECT COUNT(*) FROM connector_action WHERE origin_execution_id = ? AND handoff_closed_at IS NULL";

        HttpResponse<String> wrong = call("agent_report", json.createObjectNode().put("summary", "끝").put("connection_not_needed", "yes"), targetToken,
            line.runtimeSessionId(), line.runtimeSessionId());
        assertThat(McpInvalidParams.is(json.readTree(wrong.body()))).isTrue();
        assertThat(jdbc.queryForObject(open, Long.class, line.currentExecutionId())).isEqualTo(1);

        result(call("agent_report", json.createObjectNode().put("summary", "연결 없이 마쳤어요").put("achieved", true).put("connection_not_needed", true),
            targetToken, line.runtimeSessionId(), line.runtimeSessionId()));
        assertThat(jdbc.queryForObject(open, Long.class, line.currentExecutionId())).isZero();
        release.countDown();

        awaitTrue(() -> subtasks.findById(line.id()).orElseThrow().status() == SubtaskStatus.SUCCEEDED, "연결을 기다리지 않고 끝난다");
        jdbc.update("DELETE FROM connector_action WHERE origin_execution_id = ?", line.currentExecutionId());
    }


    @Test
    @DisplayName("단계 보고는 steps 와 칸의 단계 종류를 저장하고, 도구 정의가 두 칸을 선택 칸으로 낸다")
    void savesStepReport() throws Exception {
        DelegatedSubtask line = runningLine();
        ObjectNode arguments = json.createObjectNode().put("kind", "shopping").put("summary", "판매처를 비교하는 중이에요").put("steps", true);
        arguments.set("fields", json.createArrayNode()
            .add(json.createObjectNode().put("name", "상품 찾기와 판매처 비교").put("state", "applied").put("after", "세 곳 비교").put("stage", "find"))
            .add(json.createObjectNode().put("name", "옵션과 수량, 판매처 고르기").put("state", "not_yet").put("stage", "pick"))
            .add(json.createObjectNode().put("name", "다른 일").put("state", "not_yet").put("stage", "travel")));

        result(call("agent_report", arguments, targetToken, line.runtimeSessionId(), line.runtimeSessionId()));

        SubtaskReport report = views.report(subtasks.findById(line.id()).orElseThrow()).orElseThrow();
        assertThat(report.steps()).isTrue();
        assertThat(report.fields()).extracting(SubtaskReport.Field::stage).containsExactly("find", "pick", null);
        var schema = (Map<?, ?>)McpReportTool.definition().get("inputSchema");
        assertThat(((Map<?, ?>)schema.get("properties")).keySet()).map(Object::toString).contains("steps", "achieved", "site_blocked", "connection_not_needed");
        assertThat(((List<?>)schema.get("required")).stream().map(Object::toString).toList()).containsExactly("summary");
    }


    @Test
    @DisplayName("하위 작업이 다시 맡긴 실행이 필요 없는 연결 카드를 보고하면 보고는 저장하지 않고 카드를 닫았다고 답하며, 닫을 카드가 없으면 NOT_ALLOWED 다")
    void grandchildClosesItsOwnUnneededConnection() throws Exception {
        DelegatedSubtask line = runningLine();
        String session = McpCallSigner.newRoot();
        AgentExecution grandchild = McpCallSigner.running(executions, user.id(), line.conversationId(), TARGET_PROFILE, session);
        jdbc.update("UPDATE agent_execution SET subtask_id = ? WHERE id = ?", line.id(), grandchild.id());
        ObjectNode arguments = json.createObjectNode().put("summary", "다 했어요");

        ObjectNode unneeded = arguments.deepCopy().put("connection_not_needed", true);
        String dedupeKey = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO connector_action (public_id, user_id, agent_id, connector_id, tool_name, hermes_tool, risk, decision, passed,"
            + " origin_execution_id, conversation_id, dedupe_key, args_sha256, created_at, expires_at, handoff_need, handoff_at)"
            + " VALUES (?, ?, ?, 'google-calendar', 'list', 'mcp__google_calendar__list', 'READ', 'ALLOWED', TRUE, ?, ?, ?, ?, ?, ?, 'CONNECTION', ?)",
            ByteBuffer.allocate(16).putLong(UUID.randomUUID().getMostSignificantBits()).putLong(UUID.randomUUID().getLeastSignificantBits()).array(),
            user.id(), agents.findByCode(TARGET_CODE).orElseThrow().id(), grandchild.id(), line.conversationId(), dedupeKey, "0".repeat(64),
            Timestamp.from(Instant.now()), Timestamp.from(Instant.now().plusSeconds(600)), Timestamp.from(Instant.now()));

        JsonNode plain = refusal(call("agent_report", arguments, targetToken, session, session));
        JsonNode closed = result(call("agent_report", unneeded, targetToken, session, session));
        String outcome = jdbc.queryForObject("SELECT handoff_outcome FROM connector_action WHERE dedupe_key = ?", String.class, dedupeKey);
        JsonNode again = refusal(call("agent_report", unneeded, targetToken, session, session));

        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", grandchild.id());
        assertThat(plain.path("code").asString()).isEqualTo("NOT_ALLOWED");
        assertThat(closed.path("saved").asBoolean()).isFalse();
        assertThat(closed.path("note").asString()).contains("연결 카드를 닫았다", "결과는 답 글로 돌려준다");
        assertThat(outcome).isEqualTo("NOT_NEEDED");
        assertThat(again.path("code").asString()).isEqualTo("NOT_ALLOWED");
        assertThat(views.report(subtasks.findById(line.id()).orElseThrow())).isEmpty();
    }


    @Test
    @DisplayName("손자, 일이 아닌 대화 turn, 하위 작업에 묶인 내장 하위 에이전트가 부르면 NOT_ALLOWED 이고 저장하지 않는다")
    void otherCallersAreRefused() throws Exception {
        DelegatedSubtask line = runningLine();
        String grandchildSession = McpCallSigner.newRoot();
        AgentExecution grandchild = McpCallSigner.running(executions, user.id(), line.conversationId(), TARGET_PROFILE, grandchildSession);
        jdbc.update("UPDATE agent_execution SET subtask_id = ? WHERE id = ?", line.id(), grandchild.id());
        String turnRoot = McpCallSigner.newRoot();
        McpCallSigner.running(executions, user.id(), line.conversationId(), SHARED, turnRoot);
        String nativeChild = "child-" + UUID.randomUUID();
        jdbc.update("INSERT INTO hermes_session_binding (profile_name, session_id, user_id, origin_execution_id, root_session_id,"
            + " parent_session_id, created_at, wake_eligible) VALUES (?, ?, ?, ?, ?, ?, ?, ?)", TARGET_PROFILE, nativeChild, user.id(),
            line.currentExecutionId(), line.runtimeSessionId(), line.runtimeSessionId(), Timestamp.from(Instant.now()), false);
        ObjectNode arguments = json.createObjectNode().put("summary", "다 했어요");

        JsonNode byGrandchild = refusal(call("agent_report", arguments, targetToken, grandchildSession, grandchildSession));
        JsonNode byTurn = refusal(call("agent_report", arguments, sharedToken, turnRoot, turnRoot));
        JsonNode byNative = refusal(call("agent_report", arguments, targetToken, line.runtimeSessionId(), nativeChild));

        assertThat(List.of(byGrandchild, byTurn, byNative)).allSatisfy(refused -> assertThat(refused.path("code").asString()).isEqualTo("NOT_ALLOWED"));
        assertThat(subtasks.findById(line.id()).orElseThrow().reportText()).isNull();
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", grandchild.id());
    }


    @Test
    @DisplayName("모르는 state 는 INVALID_REPORT 로 거절하고, 모르는 키는 JSON-RPC 인자 오류다")
    void invalidReportAndUnknownKey() throws Exception {
        DelegatedSubtask line = runningLine();
        ObjectNode badState = json.createObjectNode().put("summary", "끝");
        badState.set("fields", json.createArrayNode().add(json.createObjectNode().put("name", "칸").put("state", "done")));

        JsonNode refused = refusal(call("agent_report", badState, targetToken, line.runtimeSessionId(), line.runtimeSessionId()));
        HttpResponse<String> unknown = call("agent_report", json.createObjectNode().put("summary", "끝").put("extra", 1), targetToken,
            line.runtimeSessionId(), line.runtimeSessionId());

        assertThat(refused.path("code").asString()).isEqualTo("INVALID_REPORT");
        assertThat(refused.path("message").asString()).contains("applied, waiting, not_yet");
        assertThat(McpInvalidParams.is(json.readTree(unknown.body()))).isTrue();
        assertThat(subtasks.findById(line.id()).orElseThrow().reportText()).isNull();
    }


    @Test
    @DisplayName("실제 호출로 남긴 보고가 카드 응답에 가려 보이고 일 이름이 붙으며, 다시 부르면 카드의 보고가 바뀐다")
    void reportShowsMaskedOnCardOverHttp() throws Exception {
        String root = McpCallSigner.newRoot();
        Long agentId = agents.findByCode(TARGET_CODE).orElseThrow().id();
        Conversation conversation = conversations.save(Conversation.startedBy(user.id(), "맡기기", agentId, Instant.now()));
        McpCallSigner.running(executions, user.id(), conversation.id(), SHARED, root);
        ObjectNode steps = json.createObjectNode().put("title", "프로필 정리");
        steps.set("steps", json.createArrayNode()
            .add(json.createObjectNode().put("key", "a").put("name", "헤드라인").put("agent_code", TARGET_CODE).put("task", "헤드라인을 바꿔 줘"))
            .add(json.createObjectNode().put("key", "b").put("name", "소개").put("agent_code", TARGET_CODE).put("task", "소개를 바꿔 줘")));
        long workId = result(call("agent_delegate_steps", steps, sharedToken, root, root)).path("work_id").asLong();
        DelegatedSubtask line = runningLineOf(workId);
        ObjectNode arguments = json.createObjectNode().put("kind", "travel").put("summary", "카드 4111-1111-1111-1111 로 결제했어요");
        arguments.set("fields", json.createArrayNode()
            .add(json.createObjectNode().put("name", "연락처").put("after", "dad.kim@example.com").put("state", "applied"))
            .add(json.createObjectNode().put("name", "금액").put("before", "10,000원").put("after", "12,800원").put("state", "applied"))
            .add(json.createObjectNode().put("name", "날짜").put("after", "2026-12-05").put("state", "waiting").put("wait_label", "배송 기다림")));
        arguments.set("next_action", json.createObjectNode().put("label", "가기").put("url", "http://example.com/next"));

        result(call("agent_report", arguments, targetToken, line.runtimeSessionId(), line.runtimeSessionId()));
        String body = tasksBody(conversation);

        assertThat(body).doesNotContain("dad.kim@example.com", "4111-1111-1111-1111", "http://example.com/next")
            .contains("12,800원", "2026-12-05", "배송 기다림");
        JsonNode card = cardOf(body, workId);
        JsonNode report = lineOf(card, line.id()).path("report");
        assertThat(card.path("workTitle").asString()).isEqualTo("프로필 정리");
        assertThat(report.path("kind").isNull()).isTrue();
        assertThat(report.path("nextAction").isNull()).isTrue();
        assertThat(report.path("fields").get(0).path("sensitive").asBoolean()).isTrue();
        assertThat(report.path("fields").get(0).path("after").isNull()).isTrue();
        assertThat(lineOf(card, line.id()).has("stepCount")).isTrue();

        result(call("agent_report", json.createObjectNode().put("summary", "다시 정리했어요"), targetToken,
            line.runtimeSessionId(), line.runtimeSessionId()));

        assertThat(lineOf(cardOf(tasksBody(conversation), workId), line.id()).path("report").path("summary").asString())
            .isEqualTo("다시 정리했어요");
    }


    /** 주인의 토큰으로 실제 카드 응답을 읽는다. */
    private String tasksBody(Conversation conversation) throws Exception {
        Instant now = Instant.now();
        String jwt = Jwts.builder()
            .subject(user.email())
            .claim("name", "가")
            .issuedAt(Date.from(now))
            .expiration(Date.from(now.plusSeconds(600)))
            .signWith(Keys.hmacShaKeyFor(JWT_SECRET.getBytes(StandardCharsets.UTF_8)))
            .compact();
        HttpResponse<String> response = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port
            + "/api/v1/chat/conversations/" + conversation.publicId() + "/tasks"))
            .header("Authorization", "Bearer " + jwt)
            .GET()
            .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("카드 응답: %s", response.body()).isEqualTo(200);
        return response.body();
    }


    private JsonNode cardOf(String body, long workId) {
        for (JsonNode card : json.readTree(body).path("cards")) {
            if (card.path("workId").asLong() == workId) {
                return card;
            }
        }
        throw new AssertionError("일 카드가 없다: " + body);
    }


    private static JsonNode lineOf(JsonNode card, long subtaskId) {
        for (JsonNode line : card.path("subtasks")) {
            if (line.path("subtaskId").asLong() == subtaskId) {
                return line;
            }
        }
        throw new AssertionError("카드 줄이 없다: " + card);
    }


    /** 그 일에서 실행이 도는 첫 줄을 기다린다. */
    private DelegatedSubtask runningLineOf(long workId) throws InterruptedException {
        awaitTrue(() -> subtasks.findByWorkIdOrderBySeqAsc(workId).stream().anyMatch(this::runs), "하위 작업이 돈다");
        return subtasks.findByWorkIdOrderBySeqAsc(workId).stream().filter(this::runs).findFirst().orElseThrow();
    }


    private boolean runs(DelegatedSubtask line) {
        return line.status() == SubtaskStatus.RUNNING && line.currentExecutionId() != null
            && executions.findById(line.currentExecutionId()).map(row -> row.status() == ExecutionStatus.RUNNING).orElse(false);
    }


    /** 사람 turn 이 {@code agent_delegate} 로 맡긴 하위 작업 하나가 대역 Hermes 에 붙잡혀 도는 줄이다. */
    private DelegatedSubtask runningLine() throws Exception {
        String root = McpCallSigner.newRoot();
        Long agentId = agents.findByCode(TARGET_CODE).orElseThrow().id();
        Conversation conversation = conversations.save(Conversation.startedBy(user.id(), "맡기기", agentId, Instant.now()));
        McpCallSigner.running(executions, user.id(), conversation.id(), SHARED, root);
        long workId = result(call("agent_delegate", json.createObjectNode().put("agent_code", TARGET_CODE).put("task", "프로필을 바꿔 줘"),
            sharedToken, root, root)).path("work_id").asLong();
        awaitTrue(() -> {
            DelegatedSubtask line = subtasks.findByWorkIdOrderBySeqAsc(workId).getFirst();
            return line.status() == SubtaskStatus.RUNNING && line.currentExecutionId() != null
                && executions.findById(line.currentExecutionId()).map(row -> row.status() == ExecutionStatus.RUNNING).orElse(false);
        }, "하위 작업이 돈다");
        return subtasks.findByWorkIdOrderBySeqAsc(workId).getFirst();
    }


    private HttpResponse<String> call(String tool, ObjectNode arguments, String token, String root, String session) throws Exception {
        ObjectNode sent = arguments.deepCopy();
        sent.set("_fos_ctx", McpCallSigner.context(token, tool, root, session, "call_" + UUID.randomUUID()));
        ObjectNode params = json.createObjectNode();
        params.put("name", tool);
        params.set("arguments", sent);
        ObjectNode request = json.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", 1);
        request.put("method", "tools/call");
        request.set("params", params);
        return client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(request)))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    }


    private JsonNode result(HttpResponse<String> response) {
        assertThat(response.statusCode()).as("HTTP 상태, 본문: %s", response.body()).isEqualTo(200);
        JsonNode result = json.readTree(response.body()).path("result");
        assertThat(result.path("isError").asBoolean()).as("도구 결과: %s", result).isFalse();
        return json.readTree(result.path("content").get(0).path("text").asString());
    }


    private JsonNode refusal(HttpResponse<String> response) {
        assertThat(response.statusCode()).as("HTTP 상태, 본문: %s", response.body()).isEqualTo(200);
        JsonNode result = json.readTree(response.body()).path("result");
        assertThat(result.path("isError").asBoolean()).as("도구 결과: %s", result).isTrue();
        return json.readTree(result.path("content").get(0).path("text").asString());
    }


    private static void awaitTrue(BooleanSupplier condition, String what) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError(what + " 를 10초 안에 보지 못했다");
            }
            Thread.sleep(20);
        }
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    private static HermesRunResult completed(HermesRunCommand command) {
        return HermesRunResult.of("run-" + UUID.randomUUID(), command.sessionId(), "completed", "맡은 일의 답",
            "example-model", "example-provider", new TokenUsage(3L, 0L, 2L, 5L));
    }
}
