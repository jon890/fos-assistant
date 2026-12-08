package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.orchestration.application.RunWorkLogs;
import com.bifos.assistant.orchestration.application.dto.PluginCallEnded;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.InternalResponseContract;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.worklog.application.WorkLogWriter;
import com.bifos.assistant.worklog.infra.WorkLogRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 도구 판정이 셸 명령을 허용하기 전에 작업 기록을 커밋하고, 커밋하지 못하면 막는지 실제 HTTP 와 DB 로 본다(스펙 open-agent-tools REQ12,
 * ADR-20261203 / work-log).
 *
 * <p>서명은 운영 코드가 아니라 이 테스트가 {@code hermes/plugins/fos-ctx/README.md} 의 「도구 판정」 표대로 따로 계산한다.
 */
@BackendIntegrationTest
class ShellWorkLogEndpointTest {
    private static final String PATH = "/internal/hermes/tool-guard";
    private static final String PROFILE = "shell-log-main";
    private static final Instant NOW = Instant.parse("2026-12-04T00:00:00Z");
    private static final String ARGS = "{\"command\":\"ls -al\",\"password\":\"hunter2-secret\"}";
    /** `hermes/tests/test_fos_ctx.py` 의 `TOOL_GUARD_V2_VECTOR_SIG` 와 같은 확인 값이다. */
    private static final String V2_VECTOR_SIG = "92b4451461e2823ad0a57ff6090ccc1d658a5ac2ec28296ba28ff5f68b4e0523";

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;
    @Autowired
    AppUserRepository users;
    @Autowired
    AgentRepository agents;
    @Autowired
    AgentExecutionRepository executions;
    @Autowired
    ConversationRepository conversations;
    @Autowired
    RunWorkLogs shellLogs;
    @Autowired
    WorkLogRepository logs;
    @Autowired
    OwnedTextCipher cipher;
    @Autowired
    ApplicationEventPublisher events;
    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private String token;
    private AppUser owner;
    private Agent agent;
    private RunWorkLogs target;
    private WorkLogWriter realWriter;


    @BeforeEach
    void setUp() {
        target = AopTestUtils.getTargetObject(shellLogs);
        realWriter = (WorkLogWriter)ReflectionTestUtils.getField(target, "writer");
        deleteRows();
        owner = users.save(AppUser.of("shell-log-owner@example.com", "주인", 1L, UserRole.MEMBER));
        agent = agents.save(Agent.of("bifos-" + UUID.randomUUID(), "셸 비서", PROFILE, "http://localhost", CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, owner.id()));
        token = tokens.issue(PROFILE, "main").rawToken();
    }


    @AfterEach
    void tearDown() {
        ReflectionTestUtils.setField(target, "writer", realWriter);
        deleteRows();
    }


    @Test
    @DisplayName("서명 확인 값이 fos-ctx 테스트와 같다")
    void signatureMatchesPluginVector() {
        String key = "2ce07fe9da9032a6ba2d14ea44adf290f530110a4b5d2ed67bb72384342abf8b";
        String signed = String.join("\n", "v2-tool-guard", "terminal", "fos-root-1", "fos-session-1", "call_1",
            sha256("{\"command\":\"ls\"}"), "", "");
        assertThat(hmac(key, signed)).isEqualTo(V2_VECTOR_SIG);
    }


    @Test
    @DisplayName("v2 질의의 셸 명령은 허용 전에 줄이 커밋되고 원문은 가린 뒤 봉인하며, hook 의 끝 사건이 결과를 한 번만 채운다")
    void shellCommandIsLoggedBeforeAllowAndSettledByHook() throws Exception {
        String root = room();
        String call = "call_" + UUID.randomUUID();

        assertAllowed(send(v2("terminal", root, root, call, ARGS, null, null)));

        List<Map<String, Object>> rows = rows();
        assertThat(rows).hasSize(1);
        Map<String, Object> row = rows.getFirst();
        assertThat(row.get("kind")).isEqualTo("SHELL");
        assertThat(row.get("target")).isEqualTo("실행 공간");
        assertThat(row.get("summary")).isEqualTo("실행 공간에서 명령을 실행했다").asString().doesNotContain("ls");
        assertThat(row.get("agent_name")).isEqualTo("셸 비서");
        assertThat(row.get("result")).isNull();
        assertThat(opened(row)).contains("ls -al").doesNotContain("hunter2-secret");

        assertAllowed(send(v2("terminal", root, root, call, ARGS, null, null)));
        assertThat(rows()).as("같은 호출이 다시 와도 줄은 하나다").hasSize(1);

        events.publishEvent(new PluginCallEnded(PROFILE, root, root, call, false));
        events.publishEvent(new PluginCallEnded(PROFILE, root, root, call, true));
        assertThat(rows().getFirst().get("result")).as("먼저 온 결과만 남는다").isEqualTo("DONE");
    }


    @Test
    @DisplayName("64 KiB 를 넘어 앞부분만 온 인자는 전체 바이트 수와 해시를 함께 봉인한다")
    void truncatedArgsKeepLengthAndHash() throws Exception {
        String root = room();
        String head = "{\"password\":\"hunter2-secret\",\"command\":\"echo " + "hello world ".repeat(10);
        String total = "b".repeat(64);

        assertAllowed(send(v2("write_file", root, root, "call_" + UUID.randomUUID(), head, 70_000L, total)));

        JsonNode packed = json.readTree(opened(rows().getFirst()));
        assertThat(packed.path("bytes").asLong()).isEqualTo(70_000L);
        assertThat(packed.path("sha256").asString()).isEqualTo(total);
        JsonNode kept = json.readTree(packed.path("head").asString());
        assertThat(kept.path("command").asString()).as("잘린 앞부분이 가림에 통째로 사라지지 않는다").startsWith("echo hello world");
        assertThat(packed.path("head").asString()).doesNotContain("hunter2-secret");
    }


    @Test
    @DisplayName("옛 fos-ctx 의 v1 셸 질의는 원문 없이 줄을 쓰고, 읽기만 하는 파일 도구와 셸 밖 도구는 줄이 없다")
    void legacyQueryAndReadToolsAreHandled() throws Exception {
        String root = room();

        assertAllowed(send(v1("terminal", root, root)));
        assertAllowed(send(v2("read_file", root, root, "call_" + UUID.randomUUID(), "{\"path\":\"a.txt\"}", null, null)));
        assertAllowed(send(v1("web_search", root, root)));

        List<Map<String, Object>> rows = rows();
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().get("kind")).isEqualTo("SHELL");
        assertThat(rows.getFirst().get("raw_sealed")).isNull();
    }


    @Test
    @DisplayName("작업 기록을 남기지 못하면 셸 명령을 막고 줄을 남기지 않는다")
    void failedRecordBlocks() throws Exception {
        String root = room();
        OwnedTextCipher broken = mock(OwnedTextCipher.class);
        when(broken.enabled()).thenReturn(true);
        when(broken.seal(any(), anyString(), anyString())).thenThrow(new IllegalStateException("data key"));
        ReflectionTestUtils.setField(target, "writer", new WorkLogWriter(logs, broken, Clock.systemUTC()));

        assertBlocked(send(v2("terminal", root, root, "call_" + UUID.randomUUID(), ARGS, null, null)), "작업 기록");

        assertThat(rows()).isEmpty();
    }


    @Test
    @DisplayName("실행을 풀지 못한 셸 호출은 대화의 session 이면 막고, 대화에 없는 session 은 기록 없이 통과한다")
    void unresolvedShellCallIsBlockedOnlyForConversationSessions() throws Exception {
        String stale = "fos-" + UUID.randomUUID();
        Conversation conversation = conversations.save(Conversation.startedBy(owner.id(), "끝난 대화", agent.id(), NOW));
        conversation.assignNewSession(stale);
        conversations.save(conversation);
        String outside = "fos-" + UUID.randomUUID();

        assertBlocked(send(v2("terminal", stale, stale, "call_" + UUID.randomUUID(), ARGS, null, null)), "실행 맥락");
        assertAllowed(send(v2("web_extract_like", stale, stale, "call_" + UUID.randomUUID(), "{}", null, null)));
        assertAllowed(send(v2("terminal", outside, outside, "call_" + UUID.randomUUID(), ARGS, null, null)));

        assertThat(rows()).isEmpty();
    }


    @Test
    @DisplayName("v2 의 인자가 서명과 다르거나 길이 칸이 짝이 맞지 않으면 403 이다")
    void tamperedArgsAreRejected() throws Exception {
        String root = room();
        ObjectNode body = v2("terminal", root, root, "call_" + UUID.randomUUID(), ARGS, null, null);
        body.put("args", "{\"command\":\"rm -rf /\"}");
        assertThat(send(body).statusCode()).isEqualTo(403);

        ObjectNode half = v2("terminal", root, root, "call_" + UUID.randomUUID(), ARGS, null, null);
        half.put("args_bytes", 70_000L);
        assertThat(send(half).statusCode()).isEqualTo(403);
        assertThat(rows()).isEmpty();
    }


    /** 사람이 보낸 메시지로 도는 보통 대화의 루트 session 이다. */
    private String room() {
        String root = "fos-" + UUID.randomUUID();
        Conversation conversation = Conversation.startedBy(owner.id(), "대화", agent.id(), NOW);
        conversation.assignNewSession(root);
        Conversation saved = conversations.save(conversation);
        executions.save(AgentExecution.builder().userId(owner.id()).agentId(agent.id()).conversationId(saved.id()).profileName(PROFILE)
            .hermesSessionId(root).costMode(CostMode.SUBSCRIPTION).status(ExecutionStatus.RUNNING).startedAt(NOW).build());
        return root;
    }


    private ObjectNode v1(String tool, String root, String session) {
        String call = "call_" + UUID.randomUUID();
        ObjectNode body = json.createObjectNode();
        body.put("v", 1);
        body.put("root_session_id", root);
        body.put("session_id", session);
        body.put("tool_call_id", call);
        body.put("hermes_tool", tool);
        body.put("sig", hmac(sha256(token), String.join("\n", "v1-tool-guard", tool, root, session, call)));
        return body;
    }


    private ObjectNode v2(String tool, String root, String session, String call, String args, Long totalBytes, String totalSha256) {
        ObjectNode body = json.createObjectNode();
        body.put("v", 2);
        body.put("root_session_id", root);
        body.put("session_id", session);
        body.put("tool_call_id", call);
        body.put("hermes_tool", tool);
        body.put("args", args);
        if (totalBytes != null) {
            body.put("args_bytes", totalBytes);
            body.put("args_sha256", totalSha256);
        }
        body.put("sig", hmac(sha256(token), String.join("\n", "v2-tool-guard", tool, root, session, call, sha256(args),
            totalBytes == null ? "" : totalBytes.toString(), totalSha256 == null ? "" : totalSha256)));
        return body;
    }


    private HttpResponse<String> send(ObjectNode body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + PATH))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + token)
            .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
            .build();
        return InternalResponseContract.check(client.send(request, HttpResponse.BodyHandlers.ofString()));
    }


    private void assertAllowed(HttpResponse<String> response) throws Exception {
        assertThat(response.statusCode()).as("응답: %s", response.body()).isEqualTo(200);
        assertThat(json.readTree(response.body()).path("decision").asString()).isEqualTo("allow");
    }


    private void assertBlocked(HttpResponse<String> response, String messagePart) throws Exception {
        assertThat(response.statusCode()).as("응답: %s", response.body()).isEqualTo(200);
        JsonNode answer = json.readTree(response.body());
        assertThat(answer.path("decision").asString()).isEqualTo("block");
        assertThat(answer.path("message").asString()).contains(messagePart);
    }


    private List<Map<String, Object>> rows() {
        return jdbc.queryForList("SELECT * FROM work_log WHERE user_id = ? ORDER BY id", owner.id());
    }


    private String opened(Map<String, Object> row) {
        String key = (String)row.get("source_key");
        return cipher.open(((Number)row.get("raw_key_id")).longValue(), KeyOwner.user(owner.id()), WorkLogWriter.aad(owner.id(), key),
            (String)row.get("raw_sealed")).orElseThrow();
    }


    private void deleteRows() {
        String ofUser = "(SELECT id FROM app_user WHERE email = ?)";
        jdbc.update("DELETE FROM work_log WHERE user_id IN " + ofUser, "shell-log-owner@example.com");
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        jdbc.update("DELETE FROM conversation WHERE agent_id IN (SELECT id FROM agent WHERE hermes_profile = ?)", PROFILE);
        jdbc.update("DELETE FROM agent WHERE hermes_profile = ?", PROFILE);
        jdbc.update("DELETE FROM agent_token WHERE profile_name = ?", PROFILE);
        jdbc.update("DELETE FROM app_user WHERE email = ?", "shell-log-owner@example.com");
    }


    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }


    private static String hmac(String key, String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
