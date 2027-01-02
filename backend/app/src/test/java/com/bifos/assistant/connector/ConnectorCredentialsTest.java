package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.hermes.domain.ConnectorTransport;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorSecretStore;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.domain.ConnectorField;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorRemote;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.mcp.infra.AgentTokenRepository;
import com.bifos.assistant.orchestration.trace.domain.entity.HermesSessionBinding;
import com.bifos.assistant.orchestration.trace.infra.repository.HermesSessionBindingRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ConnectorCatalogTimes;
import com.bifos.assistant.testsupport.InternalResponseContract;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.connector.secret.application.ConnectorSecretWorkLogs;
import com.bifos.assistant.worklog.application.WorkLogWriter;
import com.bifos.assistant.worklog.domain.WorkLogUnavailable;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 도구 판정의 값 표식과 값 받기 경로를 실제 HTTP 경계에서 본다(docs/features/platform/user-secret-store/design.md 의 「값 표식」, 「값 받기 경로」).
 *
 * <p>합성 사용자 A, B 가 각자 연결을 가진다. A 의 실행이 판정에서 받은 표식으로 A 연결의 값을 받고, 다른 연결과 끝난 실행과 두 번째 사용은
 * 거절된다. 값과 표식은 로그에 남지 않는다.
 */
@BackendIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class ConnectorCredentialsTest {
    private static final String POLICY = "/internal/hermes/connector-policy";
    private static final String VALUES = "/internal/connector-values";
    private static final String PROFILE = "credential-owner";
    private static final String OTHER_PROFILE = "credential-other";
    private static final String DEMO = "demo-notes";
    private static final String OPEN = "demo-open";
    private static final String PLAIN = "demo-plain";
    private static final String SECRET = "synthetic-secret-value-0123";
    private static final String OTHER_SECRET = "synthetic-other-value-4567";
    private static final Instant NOW = Instant.parse("2026-10-01T00:00:00Z");

    /** 비밀 칸 하나를 가진 로컬 플러그인이다. */
    private static final ConnectorManifest DEMO_MANIFEST = new ConnectorManifest(
        DEMO, "검사용 메모", "", List.of(new ConnectorField("token", "DEMO_TOKEN", "토큰", "", true, true, null, null)),
        "list_scopes", "demo", 2, List.of(new ConnectorTool("list_scopes", "READ", "none", null, null)), List.of(), null, false, false,
        null, null, null, null, null, null, null, null, List.of(), List.of(), null, null, false, ConnectorTransport.LOCAL);
    /** 칸이 없는 플러그인이다. 표식 없이 지금처럼 통과한다. */
    private static final ConnectorManifest PLAIN_MANIFEST = new ConnectorManifest(
        PLAIN, "칸 없는 메모", "", List.of(), "read_plain", "plain", 2,
        List.of(new ConnectorTool("read_plain", "READ", "none", null, null)), List.of(), null, false, false, null, null, null, null,
        null, null, null, null, List.of(), List.of(), null, null, false, ConnectorTransport.LOCAL);

    /** 칸 없이 중계로 붙는 원격 플러그인이다. */
    private static final ConnectorManifest OPEN_MANIFEST = new ConnectorManifest(
        OPEN, "칸 없는 원격", "", List.of(), null, "open", 2,
        List.of(new ConnectorTool("read_open", "READ", "none", null, null)), List.of(), null, false, false, null, null, null, null,
        null, null, null, null, List.of(), List.of(), null, null, false, ConnectorTransport.REMOTE,
        new ConnectorRemote("https://remote.example.test/mcp", List.of(), true));

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AgentTokenRepository tokenRepository;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    ConnectorBindingRepository bindings;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    HermesSessionBindingRepository sessions;

    @Autowired
    ConnectorSecretStore secrets;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ConnectorSecretWorkLogs secretWorkLogs;

    @Autowired
    HermesConnectorClient connector;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private String token;
    private String root;
    private AppUser owner;
    private Agent agent;
    private AgentExecution run;
    private ConnectorConnection mine;
    private ConnectorConnection theirs;


    @BeforeEach
    void setUp() {
        clearBaselineRows();
        ConnectorCatalogTimes.expire();
        when(connector.readCatalog()).thenReturn(List.of(DEMO_MANIFEST, PLAIN_MANIFEST, OPEN_MANIFEST));
        owner = users.save(AppUser.of("credential-owner@example.com", "주인", 1L, UserRole.MEMBER));
        AppUser other = users.save(AppUser.of("credential-other@example.com", "다른 사람", 1L, UserRole.MEMBER));
        agent = agents.save(agent(PROFILE, owner));
        Agent otherAgent = agents.save(agent(OTHER_PROFILE, other));
        token = tokens.issue(PROFILE, "owner").rawToken();
        root = "fos-" + UUID.randomUUID();
        run = executions.save(run(owner, agent, root));
        mine = sealedConnection(owner, DEMO, SECRET);
        theirs = sealedConnection(other, DEMO, OTHER_SECRET);
        bind(agent, mine, "demo");
        bind(otherAgent, theirs, "demo");
    }


    @Test
    @DisplayName("주인의 실행이 받은 표식은 그 연결의 값을 한 번만 받고, 거절 로그에 값과 표식이 없다")
    void ownerTicketReceivesValuesOnce(CapturedOutput output) throws Exception {
        String ticket = allowedTicket(root, root);

        HttpResponse<String> first = redeem(ticket, mine.vault());
        HttpResponse<String> second = redeem(ticket, mine.vault());

        assertThat(first.statusCode()).as("응답: %s", first.body()).isEqualTo(200);
        assertThat(json.readTree(first.body())).isEqualTo(json.readTree(
            "{\"values\":{\"token\":\"" + SECRET + "\"},\"oauth_token_url\":null}"));
        assertThat(first.headers().firstValue("Cache-Control")).hasValueSatisfying(value -> assertThat(value).contains("no-store"));
        assertThat(second.statusCode()).isEqualTo(401);
        assertThat(json.readTree(second.body())).isEqualTo(json.readTree("{\"error\":\"ticket\"}"));
        // 이미 쓴 표식은 무엇에 묶였는지도 지워져 연결 번호 없이 남는다.
        assertThat(output.getOut()).contains("connector-values rejected connection=- reason=ticket")
            .doesNotContain(ticket).doesNotContain(SECRET).doesNotContain(root);
    }


    @Test
    @DisplayName("표식으로 값을 받으면 값 없는 작업 기록 한 줄이 그 실행의 맥락으로 남고, 기록을 남기지 못하면 값을 풀지 않고 key_unavailable 이다")
    void redeemIsLoggedBeforeOpening() throws Exception {
        assertThat(redeem(allowedTicket(root, root), mine.vault()).statusCode()).isEqualTo(200);

        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM work_log WHERE user_id = ?", owner.id());
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().get("kind")).isEqualTo("SECRET");
        assertThat(rows.getFirst().get("target")).isEqualTo("검사용 메모");
        assertThat(rows.getFirst().get("summary")).isEqualTo("검사용 메모 의 연결 값을 꺼냈다");
        assertThat(((Number)rows.getFirst().get("execution_id")).longValue()).isEqualTo(run.id());
        assertThat(rows.getFirst().get("raw_sealed")).isNull();
        assertThat(rows.getFirst().get("result")).isEqualTo("DONE");

        ConnectorSecretWorkLogs target = AopTestUtils.getTargetObject(secretWorkLogs);
        WorkLogWriter real = (WorkLogWriter)ReflectionTestUtils.getField(target, "writer");
        WorkLogWriter failing = mock(WorkLogWriter.class);
        when(failing.record(any())).thenThrow(new WorkLogUnavailable("data key is unavailable"));
        ReflectionTestUtils.setField(target, "writer", failing);
        try {
            HttpResponse<String> refused = redeem(allowedTicket(root, root), mine.vault());
            assertThat(refused.statusCode()).isEqualTo(503);
            assertThat(refused.body()).contains("key_unavailable").doesNotContain(SECRET);
        } finally {
            ReflectionTestUtils.setField(target, "writer", real);
        }
        assertThat(jdbc.queryForList("SELECT id FROM work_log WHERE user_id = ?", owner.id())).hasSize(1);
    }


    @Test
    @DisplayName("같은 표식으로 다른 사용자의 연결 값을 달라고 하면 403 이고 그 값이 나가지 않는다")
    void ticketForAnotherConnectionIsRefused() throws Exception {
        String ticket = allowedTicket(root, root);

        HttpResponse<String> response = redeem(ticket, theirs.vault());

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).doesNotContain(OTHER_SECRET).contains("connection_mismatch");
    }


    @Test
    @DisplayName("실행이 끝난 뒤 쓴 표식은 409 run_inactive 다")
    void ticketAfterRunEndedIsRefused() throws Exception {
        String ticket = allowedTicket(root, root);
        jdbc.update("UPDATE agent_execution SET status = ? WHERE id = ?", ExecutionStatus.SUCCEEDED.name(), run.id());

        HttpResponse<String> response = redeem(ticket, mine.vault());

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(response.body()).contains("run_inactive").doesNotContain(SECRET);
    }


    @Test
    @DisplayName("판정 뒤 바인딩이 반영 대기로 바뀌면 not_ready, 해제로 암호문이 비면 reconnect_required 다")
    void stateAfterDecisionIsCheckedAgain() throws Exception {
        String pendingTicket = allowedTicket(root, root);
        String clearedTicket = allowedTicket(root, root);
        jdbc.update("UPDATE agent_connector_binding SET status = 'PENDING' WHERE connection_id = ?", mine.id());

        assertThat(redeem(pendingTicket, mine.vault()).body()).contains("not_ready");

        jdbc.update("UPDATE agent_connector_binding SET status = 'READY' WHERE connection_id = ?", mine.id());
        jdbc.update("UPDATE connector_connection SET secrets_sealed = NULL, secrets_key_id = NULL WHERE id = ?", mine.id());
        HttpResponse<String> cleared = redeem(clearedTicket, mine.vault());
        assertThat(cleared.statusCode()).isEqualTo(409);
        assertThat(cleared.body()).contains("reconnect_required");
    }


    @Test
    @DisplayName("등록된 하위 에이전트 session 의 표식은 끝 소식 전에는 받고, 끝 소식 뒤와 기한 뒤에는 run_inactive 다")
    void subagentTicketFollowsStopAndDeadline() throws Exception {
        String child = "fos-child-" + UUID.randomUUID();
        HermesSessionBinding registered = sessions.save(HermesSessionBinding.of(PROFILE, child, run, root, root, false));
        String live = allowedTicket(root, child);
        String stopped = allowedTicket(root, child);
        String late = allowedTicket(root, child);

        assertThat(redeem(live, mine.vault()).statusCode()).isEqualTo(200);

        // 사람이 끝낸 origin 실행도 등록된 자식에게는 요청자 판정이 그 사용자로 본다. 값 받기는 끝 소식으로 막는다.
        jdbc.update("UPDATE agent_execution SET status = ? WHERE id = ?", ExecutionStatus.SUCCEEDED.name(), run.id());
        jdbc.update("UPDATE hermes_session_binding SET created_at = ? WHERE id = ?",
            Timestamp.from(Instant.now().minusSeconds(7200)), registered.id());
        assertThat(redeem(late, mine.vault()).body()).contains("run_inactive");

        jdbc.update("UPDATE hermes_session_binding SET created_at = ?, stopped_at = ? WHERE id = ?",
            Timestamp.from(Instant.now()), Timestamp.from(Instant.now()), registered.id());
        assertThat(redeem(stopped, mine.vault()).body()).contains("run_inactive");
    }


    @Test
    @DisplayName("칸 없는 플러그인의 허용 답에는 표식이 없다")
    void pluginWithoutFieldsGetsNoTicket() throws Exception {
        ConnectorConnection plain = sealedConnection(owner, PLAIN, null);
        bind(agent, plain, "plain");

        JsonNode answer = json.readTree(policy(root, root, "mcp__plain__read_plain", "read_plain").body());

        assertThat(answer.path("decision").asString()).isEqualTo("allow");
        assertThat(answer.has("credential")).isFalse();
    }


    @Test
    @DisplayName("칸이 없어도 중계로 붙는 원격 플러그인의 허용 답에는 중계가 주인의 실행인지 볼 표식이 있다")
    void relayedPluginWithoutFieldsGetsATicket() throws Exception {
        bind(agent, sealedConnection(owner, OPEN, null), "open");

        JsonNode answer = json.readTree(policy(root, root, "mcp__open__read_open", "read_open").body());

        assertThat(answer.path("decision").asString()).isEqualTo("allow");
        assertThat(answer.path("credential").isString()).isTrue();
    }


    /** 주인의 토큰으로 판정을 받아 허용 답의 표식을 꺼낸다. */
    private String allowedTicket(String rootSessionId, String sessionId) throws Exception {
        HttpResponse<String> response = policy(rootSessionId, sessionId, "mcp__demo__list_scopes", "list_scopes");
        JsonNode answer = json.readTree(response.body());
        assertThat(answer.path("decision").asString()).as("응답: %s", response.body()).isEqualTo("allow");
        assertThat(answer.path("credential").isString()).as("응답: %s", response.body()).isTrue();
        return answer.path("credential").asString();
    }


    private HttpResponse<String> policy(String rootSessionId, String sessionId, String hermesTool, String tool) throws Exception {
        String body = McpCallSigner.policyBody(token, hermesTool, tool, rootSessionId, sessionId, "call-" + UUID.randomUUID(), "{}")
            .toString();
        return InternalResponseContract.check(client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + POLICY))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + token)
            .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString()));
    }


    private HttpResponse<String> redeem(String ticket, String connection) throws Exception {
        String body = json.writeValueAsString(Map.of("ticket", ticket, "connection", connection, "connector", DEMO));
        return InternalResponseContract.check(client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + VALUES))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString()));
    }


    /** READY 연결을 만들고 값을 암호문 칸에 쓴다. 값이 null 이면 빈 값을 감싼다. */
    private ConnectorConnection sealedConnection(AppUser user, String connectorId, String secret) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            ConnectorConnection connection = ConnectorConnection.pending(user.id(), connectorId, NOW);
            connection.ready(NOW);
            ConnectorConnection saved = connections.saveAndFlush(connection);
            secrets.seal(saved, secret == null ? Map.of() : Map.of("token", secret));
            return saved;
        });
    }


    private void bind(Agent target, ConnectorConnection connection, String server) {
        ConnectorBinding binding = ConnectorBinding.pending(target, connection, server, NOW);
        binding.ready(NOW);
        bindings.save(binding);
    }


    private static Agent agent(String profile, AppUser user) {
        return Agent.of("credential-" + UUID.randomUUID(), "검사", profile, "http://localhost", CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, user.id());
    }


    private static AgentExecution run(AppUser user, Agent agent, String rootSessionId) {
        return AgentExecution.builder().userId(user.id()).agentId(agent.id()).conversationId(7L).profileName(agent.hermesProfile())
            .hermesSessionId(rootSessionId).costMode(CostMode.SUBSCRIPTION).status(ExecutionStatus.RUNNING).startedAt(NOW).build();
    }


    /** 준비한 줄만 보도록 기준 상태에 든 줄을 비운다. 검사가 남긴 줄은 공통 리스너가 되돌린다. */
    private void clearBaselineRows() {
        bindings.deleteAll();
        connections.deleteAll();
        agents.deleteAll();
        tokenRepository.deleteAll();
        users.deleteAll();
    }
}
