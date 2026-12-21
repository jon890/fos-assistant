package com.bifos.assistant.mcp;

import com.bifos.assistant.testsupport.McpInvalidParams;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.application.ConnectorBindingService;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorField;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorTool;
import com.bifos.assistant.hermes.application.dto.SoulDocument;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesDashboardClient;
import com.bifos.assistant.hermes.infra.HermesProfileKeyStore;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ConnectorState;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.InstallResult;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ProbeResult;
import com.bifos.assistant.hermes.application.port.HermesSkillClient;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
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
 * 실제 HTTP 경계에서 「새 전문 에이전트를 만들어 붙이기」 승인 카드의 계약을 확인한다(스펙 service-concepts REQ15-REQ18, 비서 중심 대화 스펙
 * REQ9, DECISION25). 계약은 {@code docs/features/chat/assistant-hub/design.md} 의 「PR3」 이 갖는다. 대화의 에이전트는 기본 비서다.
 *
 * <p>테스트 클래스에 트랜잭션을 두지 않는다. 승인한 붙이기는 승인 트랜잭션 밖에서 돌아야 한다. 대시보드의 커넥터, 스킬, 도구 목록
 * 경로만 대역이다.
 */
@BackendIntegrationTest
class McpConnectorAttachToolTest {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String PROFILE = "mcp-connector-attach";
    private static final String TOOL = "connector_attach";
    private static final String DEMO = "attach-notes";
    private static final String TITLE_OF_CHAT = "붙이기 대화";
    private static final ConnectorManifest MANIFEST = new ConnectorManifest(
        DEMO,
        "검사용 메모",
        "",
        List.of(new ConnectorField("token", "DEMO_TOKEN", "토큰", "", true, true, null, null)),
        "list_scopes",
        "attachdemo",
        2,
        List.of(
            new ConnectorTool("list_scopes", "READ", "none", null, null),
            new ConnectorTool("write_note", "WRITE", "required", null, null),
            new ConnectorTool("edit_note", "WRITE", "required", null, null)),
        List.of());

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ConnectorActionRepository actions;

    @Autowired
    ConnectorConnectionService connectionService;

    @Autowired
    ConnectorBindingService bindingService;

    @Autowired
    ConnectorBindingRepository bindings;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    HermesSkillClient skills;

    @Autowired
    HermesToolsetClient toolsets;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    HermesDashboardClient dashboard;

    @Autowired
    HermesProfileKeyStore keyStore;

    @Autowired
    TestPrimaryAgents primaries;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private AppUser dad;
    private Agent agent;
    private String token;
    private String root;
    private Conversation conversation;
    private AgentExecution run;


    @BeforeEach
    void setUp() {
        clean();
        when(connector.readCatalog()).thenReturn(List.of(MANIFEST));
        when(connector.call(anyString(), anyString(), anyMap(), nullable(String.class)))
            .thenReturn(CallResult.success(MAPPER.readTree("{\"ok\":true}")));
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false, true));
        when(connector.unbindConnector(anyString(), anyString(), anyString())).thenReturn(new InstallResult(false, false));
        when(connector.readConnector(anyString(), anyString()))
            .thenReturn(new ConnectorState("p", true, true, false, true, HermesConnectorClient.MODE_BIND));
        when(connector.probe(anyString(), anyString())).thenReturn(new ProbeResult(true, List.of("list_scopes")));
        when(skills.list(anyString())).thenReturn(List.of());
        when(toolsets.readEnabled(anyString(), anyString())).thenReturn(List.of("web"));
        when(dashboard.readSoul(anyString())).thenReturn(new SoulDocument("기본 성격", true));
        dad = users.save(AppUser.of("attach-dad-" + UUID.randomUUID() + "@example.com", "아빠", 4472L, UserRole.MEMBER));
        token = tokens.issue(PROFILE, "connector-attach").rawToken();
        agent = agents.save(Agent.of(
            "attach-agent", "메모 비서", PROFILE, "http://runtime.test/p/" + PROFILE, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, dad.id()));
        primaries.make(dad, agent);
        conversation = conversations.save(Conversation.startedBy(dad.id(), TITLE_OF_CHAT, agent.id(), Instant.now()));
        root = McpCallSigner.newRoot();
        run = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, root);
    }


    @AfterEach
    void tearDown() {
        agents.findAll().stream()
            .filter(Agent::profileManaged)
            .map(Agent::hermesProfile)
            .forEach(keyStore::delete);
        clean();
    }


    @Test
    @DisplayName("같은 연결을 두 스레드가 함께 붙여도 담당은 하나이고 두 요청 모두 그 담당을 돌려받는다")
    void concurrentCallsShareSpecialist() throws Exception {
        connect();
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var calls = IntStream.range(0, 2).mapToObj(index -> pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return call(DEMO);
            })).toList();
            var first = calls.get(0).get(30, TimeUnit.SECONDS);
            var second = calls.get(1).get(30, TimeUnit.SECONDS);
            assertThat(isError(first)).as(text(first)).isFalse();
            assertThat(isError(second)).as(text(second)).isFalse();
            assertThat(agents.findAll()).filteredOn(agent -> "검사용 메모 담당".equals(agent.name()))
                .singleElement().satisfies(agent -> {
                    assertThat(text(first)).contains(agent.code());
                    assertThat(text(second)).contains(agent.code());
                });
            assertThat(actions.findAll()).isEmpty();
        }
    }


    @Test
    @DisplayName("붙이기 도구는 승인 카드 없이 「<서비스> 담당」 을 만들어 그 연결을 붙이고 비서에는 붙이지 않으며, 다시 부르면 그 에이전트를 알린다")
    void createsSpecialistWithoutApproval() throws Exception {
        connect();

        JsonNode result = call(DEMO);

        assertThat(isError(result)).as(text(result)).isFalse();
        Agent specialist = agents.findAll().stream()
            .filter(candidate -> "검사용 메모 담당".equals(candidate.name()))
            .findFirst()
            .orElseThrow();
        assertThat(text(result)).contains("\"status\":\"attached\"", specialist.code(), "\"agent_status\":\"pending\"", "몇 분 안에");
        assertThat(actions.findAll()).as("승인 카드를 만들지 않는다").isEmpty();
        assertThat(specialist.ownerUserId()).isEqualTo(dad.id());
        assertThat(specialist.visibility()).isEqualTo(AgentVisibility.PRIVATE);
        assertThat(bindingService.listForAgent(current(dad), specialist.code()).connections())
            .singleElement()
            .satisfies(bound -> {
                assertThat(bound.connectorId()).isEqualTo(DEMO);
                assertThat(bound.bound()).isTrue();
            });
        assertThat(bindingService.listForAgent(current(dad), agent.code()).connections())
            .allSatisfy(bound -> assertThat(bound.bound()).isFalse());

        JsonNode again = call(DEMO);
        assertThat(isError(again)).as(text(again)).isFalse();
        // 준비에서 붙이기가 profile 다시 읽기를 기다리게 두어 아직 쓸 수 없다.
        assertThat(text(again)).contains("specialist_attached", specialist.code(), "\"agent_status\":\"pending\"");
        assertThat(bindings.findAll()).hasSize(1);
    }


    @Test
    @DisplayName("기본 비서에만 붙어 있으면 이미 붙은 것으로, 전문 에이전트가 있으면 카드 없이 그 에이전트를, 그 에이전트가 꺼졌으면 카드 없이 연결 화면을 알린다")
    void pointsToAttachedSpecialistOrKeepsPrimary() throws Exception {
        connect();
        bindingService.bind(current(dad), agent.code(), DEMO);

        JsonNode primaryOnly = call(DEMO);

        assertThat(isError(primaryOnly)).as(text(primaryOnly)).isFalse();
        assertThat(text(primaryOnly)).contains("already_attached");
        Agent shopper = agents.save(Agent.of(
            "attach-other-agent", "메모 담당", PROFILE + "-2", "http://runtime.test/p/" + PROFILE + "-2", CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, dad.id()));
        bindingService.bind(current(dad), shopper.code(), DEMO);
        // profile 다시 읽기가 끝나 지금 쓸 수 있는 붙임으로 둔다.
        jdbc.update("UPDATE agent_connector_binding SET status = 'READY', restart_required = FALSE WHERE agent_id = ?", shopper.id());

        JsonNode specialist = call(DEMO);

        assertThat(isError(specialist)).as(text(specialist)).isFalse();
        assertThat(text(specialist)).contains(
            "specialist_attached", "\"agent_code\":\"" + shopper.code() + "\"", "메모 담당", "\"agent_status\":\"ready\"", "agent_delegate");
        assertThat(actions.findAll()).isEmpty();

        bindingService.unbind(current(dad), agent.code(), DEMO);
        jdbc.update("UPDATE agent SET enabled = false WHERE id = ?", shopper.id());

        JsonNode disabled = call(DEMO);

        assertThat(isError(disabled)).isTrue();
        assertThat(text(disabled)).contains("specialist_unavailable", "\"link\":\"/connections/" + DEMO + "\"");
        assertThat(actions.findAll()).isEmpty();
    }


    @Test
    @DisplayName("재시작이 필요한 붙이기는 관리자 확인 뒤에 쓸 수 있다고 알리고, 그동안 다시 부르면 새로 만들지 않고 반영 대기를 알린다")
    void tellsRestart() throws Exception {
        connect();
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(true, false));

        JsonNode attached = call(DEMO);

        assertThat(isError(attached)).as(text(attached)).isFalse();
        assertThat(text(attached)).contains("\"status\":\"attached\"", "관리자가 반영을 확인하면");

        JsonNode waiting = call(DEMO);

        assertThat(isError(waiting)).as(text(waiting)).isFalse();
        assertThat(text(waiting)).contains("specialist_attached", "검사용 메모 담당", "\"agent_status\":\"pending\"", "아직 맡기지 말고");
        assertThat(bindings.findAll()).hasSize(1);
    }


    @Test
    @DisplayName("설치 호출이 실패하면 만든 에이전트를 거두고 붙이지 못했다고 알리며 연결 화면 링크를 준다")
    void withdrawsWhenInstallFails() throws Exception {
        connect();
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenThrow(new IllegalStateException("dashboard down"));

        JsonNode failed = call(DEMO);

        assertThat(isError(failed)).isTrue();
        assertThat(text(failed)).contains("attach_failed", "붙이지 못했다", "\"link\":\"/connections/" + DEMO + "\"");
        assertThat(actions.findAll()).isEmpty();
        assertThat(agents.findAll()).noneMatch(candidate -> "검사용 메모 담당".equals(candidate.name()) && !candidate.isDeleted());
    }


    @Test
    @DisplayName("연결이 준비되지 않았으면 카드 없이 그 플러그인의 연결 화면 링크를 주고, 없는 플러그인은 목록 화면 링크를 준다")
    void pointsToConnectionScreenWhenNotConnected() throws Exception {
        JsonNode notConnected = call(DEMO);

        assertThat(isError(notConnected)).isTrue();
        assertThat(text(notConnected)).contains("not_connected", "\"link\":\"/connections/" + DEMO + "\"");

        JsonNode missing = call("no-such-plugin");

        assertThat(isError(missing)).isTrue();
        assertThat(text(missing)).contains("not_found", "\"link\":\"/connections\"");
        assertThat(actions.findAll()).isEmpty();
        assertThat(McpInvalidParams.is(send(json.createObjectNode()))).isTrue();
        assertThat(McpInvalidParams.is(send(json.createObjectNode().put("connector", 7)))).isTrue();
        assertThat(McpInvalidParams.is(send(json.createObjectNode().put("connector", DEMO).put("agent", "other")))).isTrue();
    }


    @Test
    @DisplayName("다른 사용자가 연결한 서비스는 내 연결이 아니라서 카드 없이 연결 화면 링크를 준다")
    void othersConnectionIsNotMine() throws Exception {
        AppUser other = users.save(AppUser.of("attach-mom-" + UUID.randomUUID() + "@example.com", "엄마", 4472L, UserRole.MEMBER));
        connectionService.register(current(other), DEMO, Map.of("token", "demo_ok_0123456789"));

        JsonNode result = call(DEMO);

        assertThat(isError(result)).isTrue();
        assertThat(text(result)).contains("not_connected");
        assertThat(actions.findAll()).isEmpty();
    }


    @Test
    @DisplayName("먼저 살펴보기는 쓰기를 켰어도 사람 없이 새 에이전트를 만들지 않는다")
    void checkTreeNeverAttaches() throws Exception {
        connect();
        long before = agents.count();
        for (boolean writes : List.of(false, true)) {
            ProactiveCheck check = ProactiveCheck.started(dad.id(), agent.id(), conversation.id(), CheckTrigger.MANUAL, writes, Instant.now());
            check.attachRoot(run.id(), root);
            ProactiveCheck saved = checks.save(check);
            try {
                assertThat(isError(call(DEMO))).isTrue();
                assertThat(bindings.findAll()).isEmpty();
                assertThat(agents.count()).isEqualTo(before);
            } finally {
                checks.delete(saved);
            }
        }
    }


    private void connect() {
        connectionService.register(current(dad), DEMO, Map.of("token", "demo_ok_0123456789"));
    }


    private List<String> notices() {
        return messages.findByConversationIdOrderByIdAsc(conversation.id()).stream()
            .filter(message -> message.role() == MessageRole.SYSTEM)
            .map(message -> message.content())
            .toList();
    }


    private JsonNode call(String connectorId) throws Exception {
        return send(json.createObjectNode().put("connector", connectorId));
    }


    private JsonNode send(ObjectNode arguments) throws Exception {
        ObjectNode request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        request.putObject("params").put("name", TOOL).set("arguments", arguments);
        HttpResponse<String> response = client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(McpCallSigner.withContext(request.toString(), token, root)))
                .build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        if (body.has("result")) {
            McpToolResultShape.assertCallToolResult(TOOL, body.path("result"));
        }
        return body;
    }


    private void clean() {
        actions.deleteAll();
        bindings.deleteAll();
        connections.deleteAll();
        jdbc.update("DELETE FROM chat_message WHERE conversation_id IN (SELECT id FROM conversation WHERE title = ?)", TITLE_OF_CHAT);
        jdbc.update("DELETE FROM conversation WHERE title = ?", TITLE_OF_CHAT);
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        jdbc.update("DELETE FROM agent WHERE hermes_profile IN (?, ?)", PROFILE, PROFILE + "-2");
        if (dad != null) {
            jdbc.update("DELETE FROM agent WHERE owner_user_id = ?", dad.id());
        }
    }


    private static CurrentUser current(AppUser user) {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private static boolean isError(JsonNode result) {
        return result.path("result").path("isError").asBoolean();
    }


    private static String text(JsonNode result) {
        return result.path("result").path("content").get(0).path("text").asString();
    }
}
