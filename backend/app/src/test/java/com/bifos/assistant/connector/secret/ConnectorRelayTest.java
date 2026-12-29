package com.bifos.assistant.connector.secret;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.when;

import com.bifos.assistant.hermes.domain.ConnectorTransport;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.application.ConnectorDetachments;
import com.bifos.assistant.connector.connection.application.port.ConnectorRelayProbe;
import com.bifos.assistant.connector.connection.config.ConnectorBindingProperties;
import com.bifos.assistant.connector.secret.application.RelayConnectSignals;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorRelayTokens;
import com.bifos.assistant.connector.connection.infra.ConnectorSecretStore;
import com.bifos.assistant.connector.secret.application.ConnectorCredentials;
import com.bifos.assistant.connector.secret.application.dto.CredentialGrant;
import com.bifos.assistant.connector.secret.infra.RemoteMcpProbe;
import com.bifos.assistant.connector.secret.infra.RemoteMcpTransport;
import com.bifos.assistant.hermes.domain.ConnectorField;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorRemote;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ConnectorCatalogTimes;
import com.bifos.assistant.testsupport.LockWaitQuery;
import com.bifos.assistant.testsupport.MysqlCase;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 원격 중계를 실제 HTTP 로 본다(docs/features/platform/user-secret-store/design.md 의 「PR3 원격 중계」, 스펙 REQ7, REQ8).
 *
 * <p>대역 원격 서버를 띄우고 카탈로그의 원격 주소를 그것으로 둔다. 목록 요청은 값 없이, 주인의 실행이 받은 표식이 있는 도구 호출만 값과 함께 원격에
 * 닿는다. 값 없는 요청을 401 로 거절하는 서버에는 마지막 목록으로 답한다. 값과 표식은 응답과 로그에 남지 않는다.
 */
@BackendIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
@OverrideProperties("assistant.browser.gateway-base-url=http://cp.example.test/internal/browser-gateway")
class ConnectorRelayTest {
    private static final String REMOTE = "remote-notes";
    private static final String PROFILE = "relay-owner";
    private static final String OTHER_PROFILE = "relay-other";
    private static final String SECRET = "synthetic-relay-key-0123";
    private static final Instant NOW = Instant.parse("2026-10-01T00:00:00Z");
    private static final String SNAPSHOT = "{\"v\":1,\"initialize\":{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{\"tools\":{},"
        + "\"resources\":{}},\"serverInfo\":{\"name\":\"remote\"}},\"tools\":{\"tools\":[{\"name\":\"search\",\"inputSchema\":"
        + "{\"type\":\"object\",\"properties\":{\"q\":{\"type\":\"string\"}},\"additionalProperties\":false}}]}}";

    private static final ConnectorTool READ_SEARCH = new ConnectorTool("search", "READ", "none", null, null);

    @LocalServerPort
    int port;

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
    ConnectorSecretStore secrets;

    @Autowired
    ConnectorCredentials credentials;

    @Autowired
    ConnectorRelayTokens relayTokens;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    Clock clock;

    @Autowired
    ConnectorBindingProperties properties;

    @Autowired
    ConnectorDetachments detachments;

    @Autowired
    RelayConnectSignals signals;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ConnectorConnectionService service;

    @Autowired
    ConnectorRelayProbe relayProbe;

    @Autowired
    RemoteMcpTransport transport;

    @Autowired
    HermesConnectorClient connector;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private final List<Seen> seen = new CopyOnWriteArrayList<>();
    private HttpServer remote;
    private ConnectorRemote server;
    /** 대역 원격 서버가 쪽마다 주는 도구 목록이다. */
    private volatile List<String> pages;
    /** 참이면 대역 원격 서버가 값 없는 요청을 401 로 거절한다. */
    private volatile boolean locked;
    private volatile boolean forbidden;
    /** 원격 서버가 목록 요청을 받은 뒤 답하기 전에 끼어드는 일이다. */
    private volatile Runnable beforeListing = () -> {
    };
    /** 참이면 대역 원격 서버가 모든 요청에 302 로 답한다. */
    private volatile boolean redirecting;
    /** {@link #heldWhileWriting} 이 잠금을 기다리는 요청을 보았는지다. */
    private CompletableFuture<Boolean> lockWaited;
    private AppUser owner;
    private Agent agent;
    private AgentExecution run;
    private ConnectorConnection connection;
    private long bindingId;
    private String root;


    /** 대역 원격 서버가 받은 요청이다. */
    private record Seen(String method, String session, String auth, JsonNode body) {
    }


    @BeforeEach
    void setUp() throws IOException {
        ConnectorCatalogTimes.expire();
        remote = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        remote.createContext("/mcp", this::answer);
        remote.setExecutor(Executors.newCachedThreadPool());
        remote.start();
        pages = List.of("{\"name\":\"search\",\"inputSchema\":{\"type\":\"object\",\"additionalProperties\":false}}");
        ConnectorRemote declared = new ConnectorRemote("http://127.0.0.1:" + remote.getAddress().getPort() + "/mcp",
            List.of(new ConnectorRemote.Header("Authorization", "Bearer ", "api_key")));
        server = declared;
        catalog(1);
        owner = users.save(AppUser.of("relay-owner@example.com", "주인", 1L, UserRole.MEMBER));
        agent = agents.save(Agent.of("relay-" + UUID.randomUUID(), "검사", PROFILE, "http://localhost", CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, owner.id()));
        root = "fos-" + UUID.randomUUID();
        run = executions.save(AgentExecution.builder().userId(owner.id()).agentId(agent.id()).conversationId(7L)
            .profileName(PROFILE).hermesSessionId(root).costMode(CostMode.SUBSCRIPTION).status(ExecutionStatus.RUNNING).startedAt(NOW)
            .build());
        connection = new TransactionTemplate(transactionManager).execute(status -> {
            ConnectorConnection created = ConnectorConnection.pending(owner.id(), REMOTE, NOW);
            created.ready(NOW);
            ConnectorConnection saved = connections.saveAndFlush(created);
            secrets.seal(saved, Map.of("api_key", SECRET));
            return saved;
        });
        ConnectorBinding binding = ConnectorBinding.pending(agent, connection, "remote", NOW);
        binding.ready(NOW);
        bindingId = bindings.save(binding).id();
    }


    private void catalog(int schema, ConnectorTool... tools) {
        when(connector.readCatalog()).thenReturn(List.of(new ConnectorManifest(
            REMOTE, "원격 메모", "", List.of(new ConnectorField("api_key", "REMOTE_API_KEY", "키", "", true, true, null, null)),
            "search", "remote", schema, List.of(tools), List.of(), null, false, false, null, null, null, null, null, null, null, null,
            List.of(), List.of(), null, null, false, ConnectorTransport.REMOTE, server)));
        ConnectorCatalogTimes.expire();
    }


    @AfterEach
    void tearDown() {
        remote.stop(0);
    }


    @Test
    @DisplayName("첫 탐색은 같은 번호로 미지원을 알리고 기존 초기화와 도구 목록 조회만 원격에 보낸다")
    void rejectsDiscoveryBeforeLegacyHandshake() throws Exception {
        HttpResponse<String> discovery = post("""
            {"jsonrpc":"2.0","id":0,"method":"server/discover","params":{}}
            """, null);

        assertThat(discovery.statusCode()).isEqualTo(404);
        assertThat(discovery.headers().firstValue("Content-Type")).hasValueSatisfying(type -> assertThat(type).startsWith("application/json"));
        assertThat(discovery.headers().firstValue("Mcp-Session-Id")).isEmpty();
        assertThat(json.readTree(discovery.body())).isEqualTo(json.readTree("""
            {"jsonrpc":"2.0","id":0,"error":{"code":-32601,"message":"Method not found"}}
            """));
        assertThat(seen).isEmpty();

        String session = post(rpc("initialize", "{}"), null).headers().firstValue("Mcp-Session-Id").orElseThrow();
        post("""
            {"jsonrpc":"2.0","method":"notifications/initialized"}
            """, session);
        JsonNode listed = json.readTree(post(rpc("tools/list", "{}"), session).body());
        assertThat(listed.at("/result/tools/0/name").asString()).isEqualTo("search");
        assertThat(seen).extracting(Seen::method).containsExactly("initialize", "notifications/initialized", "tools/list");
        assertThat(seen).extracting(Seen::auth).containsOnlyNulls();
    }


    @Test
    @DisplayName("해제한 연결의 탐색은 미지원 본문 없이 거절하고 원격에 보내지 않는다")
    void rejectsDiscoveryOnDisconnectedBinding() throws Exception {
        jdbc.update("UPDATE connector_connection SET status = 'DISCONNECTED' WHERE id = ?", connection.id());

        HttpResponse<String> response = post(rpc("server/discover", "{}"), null);

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).isEmpty();
        assertThat(seen).isEmpty();
    }


    @Test
    @DisplayName("초기화의 실제 권한 거절과 다른 메서드의 인증 거절은 그대로 넘긴다")
    void preservesRemoteRefusals() throws Exception {
        forbidden = true;
        assertThat(post(rpc("initialize", "{}"), null).statusCode()).isEqualTo(403);
        forbidden = false;
        locked = true;
        assertThat(post(rpc("resources/list", "{}"), null).statusCode()).isEqualTo(401);
        assertThat(seen).extracting(Seen::method).containsExactly("initialize", "resources/list");
    }


    @Test
    @DisplayName("목록 요청은 값 없이 가고 닫힌 스키마가 열리며, 표식이 있는 도구 호출만 값이 든 헤더로 가고 SSE 답이 그대로 온다")
    void relaysListsWithoutValuesAndCallsWithValues(CapturedOutput output) throws Exception {
        HttpResponse<String> initialized = post(rpc("initialize", "{}"), null);
        HttpResponse<String> listed = post(rpc("tools/list", "{}"), "s-1");
        String ticket = ticket(PROFILE);
        HttpResponse<String> called = post(call(ticket), "s-1");

        assertThat(initialized.statusCode()).isEqualTo(200);
        assertThat(initialized.headers().firstValue("Mcp-Session-Id")).contains("s-1");
        JsonNode tools = json.readTree(listed.body()).path("result").path("tools");
        assertThat(tools.get(0).path("inputSchema").has("additionalProperties")).isFalse();
        assertThat(called.headers().firstValue("Content-Type")).hasValueSatisfying(type -> assertThat(type).startsWith("text/event-stream"));
        assertThat(called.body()).contains("\"found\"");
        assertThat(seen).extracting(Seen::auth).containsExactly(null, null, "Bearer " + SECRET);
        JsonNode forwarded = seen.get(2).body().path("params").path("arguments");
        assertThat(forwarded.has("_fos_credential")).isFalse();
        assertThat(forwarded.path("q").asString()).isEqualTo("a");
        assertThat(initialized.body() + listed.body() + called.body() + output.getAll()).doesNotContain(SECRET).doesNotContain(ticket);
    }


    @Test
    @DisplayName("표식이 없거나 다른 profile 의 표식이거나 이미 쓴 표식이거나 실행이 끝났으면 원격에 보내지 않고 오류 결과로 답한다")
    void refusedCallsNeverReachTheRemote(CapturedOutput output) throws Exception {
        String used = ticket(PROFILE);
        post(call(used), "s-1");
        seen.clear();

        List<String> texts = List.of(
            errorText(post(rpc("tools/call", "{\"name\":\"search\",\"arguments\":{\"q\":\"a\"}}"), "s-1")),
            errorText(post(call(ticket(OTHER_PROFILE)), "s-1")),
            errorText(post(call(used), "s-1")));
        String late = ticket(PROFILE);
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", run.id());
        String inactive = errorText(post(call(late), "s-1"));

        assertThat(texts).containsExactly(
            "connector-relay: 연결 값을 받지 못했다(ticket).\n다음 방법: 사용자에게 연결 화면에서 연결을 확인해 달라고 알린다",
            "connector-relay: 연결 값을 받지 못했다(connection_mismatch).\n다음 방법: 사용자에게 연결 화면에서 연결을 확인해 달라고 알린다",
            "connector-relay: 연결 값을 받지 못했다(ticket).\n다음 방법: 사용자에게 연결 화면에서 연결을 확인해 달라고 알린다");
        assertThat(inactive).contains("(run_inactive)");
        assertThat(seen).isEmpty();
        assertThat(output.getAll()).contains("connector-relay rejected binding=" + bindingId + " reason=ticket")
            .doesNotContain(SECRET).doesNotContain(used);
    }


    @Test
    @DisplayName("값 없는 요청을 거절하는 서버면 마지막 목록으로 답하고, 그 session 의 도구 호출은 원격 session 을 따로 열어 값과 함께 보낸 뒤 닫는다")
    void lockedRemoteIsAnsweredFromTheLastList(CapturedOutput output) throws Exception {
        locked = true;
        jdbc.update("UPDATE connector_connection SET relay_tools = ? WHERE id = ?", SNAPSHOT, connection.id());

        HttpResponse<String> initialized = post(rpc("initialize", "{}"), null);
        String session = initialized.headers().firstValue("Mcp-Session-Id").orElseThrow();
        HttpResponse<String> listed = post(rpc("tools/list", "{}"), session);
        HttpResponse<String> pinged = post(rpc("ping", "{}"), session);
        HttpResponse<String> other = post(rpc("resources/list", "{}"), session);
        HttpResponse<String> stream = client.send(request(session).GET().build(), HttpResponse.BodyHandlers.ofString());
        seen.clear();
        String ticket = ticket(PROFILE);
        HttpResponse<String> called = post(call(ticket), session);

        assertThat(session).startsWith("fos-relay-");
        JsonNode capabilities = json.readTree(initialized.body()).path("result").path("capabilities");
        assertThat(capabilities.has("tools")).isTrue();
        assertThat(capabilities.has("resources")).isFalse();
        JsonNode tool = json.readTree(listed.body()).path("result").path("tools").get(0);
        assertThat(tool.path("name").asString()).isEqualTo("search");
        assertThat(tool.path("inputSchema").has("additionalProperties")).isFalse();
        assertThat(json.readTree(pinged.body()).path("result").isObject()).isTrue();
        assertThat(json.readTree(other.body()).path("error").path("code").asInt()).isEqualTo(-32601);
        assertThat(stream.statusCode()).isEqualTo(405);
        assertThat(json.readTree(called.body()).path("result").path("content").get(0).path("text").asString()).isEqualTo("found");
        assertThat(seen).extracting(Seen::method).containsExactly("initialize", "notifications/initialized", "tools/call", "DELETE");
        assertThat(seen).extracting(Seen::auth).containsOnly("Bearer " + SECRET);
        assertThat(seen.get(2).session()).isEqualTo("s-1");
        assertThat(called.body() + output.getAll()).doesNotContain(SECRET).doesNotContain(ticket);
    }


    @Test
    @DisplayName("마지막 목록이 없으면 원격 서버의 401 을 넘기되 WWW-Authenticate 는 넘기지 않고, 값을 넣은 호출의 401 은 오류 결과다")
    void lockedRemoteWithoutListPassesTheRefusal() throws Exception {
        locked = true;

        HttpResponse<String> initialized = post(rpc("initialize", "{}"), null);

        assertThat(initialized.statusCode()).isEqualTo(401);
        assertThat(initialized.headers().firstValue("WWW-Authenticate")).isEmpty();
        jdbc.update("UPDATE connector_connection SET secrets_sealed = NULL WHERE id = ?", connection.id());
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> secrets.seal(connections.findById(connection.id()).orElseThrow(), Map.of("api_key", "synthetic-wrong-key")));
        HttpResponse<String> called = post(call(ticket(PROFILE)), "s-1");
        assertThat(errorText(called)).contains("(credential_rejected)").contains("다시 연결해 달라고");
        assertThat(called.headers().firstValue("WWW-Authenticate")).isEmpty();
    }


    @Test
    @DisplayName("틀린 표식과 해제한 연결의 표식은 404 이고, 원격 서버의 redirect 는 따라가지 않고 502 다")
    void unknownTokensAndRedirects() throws Exception {
        String path = relayPath();
        HttpResponse<String> forged = client.send(HttpRequest.newBuilder(URI.create(
            "http://localhost:" + port + path.substring(0, path.lastIndexOf('.') + 1) + "A".repeat(43)))
            .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(rpc("ping", "{}"))).build(),
            HttpResponse.BodyHandlers.ofString());
        redirecting = true;
        HttpResponse<String> redirected = post(rpc("tools/list", "{}"), null);
        jdbc.update("UPDATE connector_connection SET status = 'DISCONNECTED' WHERE id = ?", connection.id());
        HttpResponse<String> released = post(rpc("ping", "{}"), null);

        assertThat(forged.statusCode()).isEqualTo(404);
        assertThat(redirected.statusCode()).isEqualTo(502);
        assertThat(released.statusCode()).isEqualTo(404);
    }


    @Test
    @DisplayName("이번 설치 뒤에 gateway 가 중계로 새로 붙어 도구 목록까지 받으면 반영 예정 시각을 지금으로 당긴다")
    void newConnectionAdvancesApplyDue() throws Exception {
        Instant installedAt = clock.instant().minusSeconds(5);
        prepare(installedAt.plus(properties.applyDelay()));

        post(rpc("initialize", "{}"), null);
        assertThat(due()).as("도구 목록을 받기 전").isAfter(clock.instant());
        post(rpc("tools/list", "{}"), "s-1");

        assertThat(due()).isBeforeOrEqualTo(clock.instant());
    }


    @Test
    @DisplayName("값 없는 요청을 거절하는 서버라 마지막 목록으로 답한 연결도 반영 예정 시각을 당긴다")
    void cachedListAlsoAdvancesApplyDue() throws Exception {
        locked = true;
        jdbc.update("UPDATE connector_connection SET relay_tools = ? WHERE id = ?", SNAPSHOT, connection.id());
        prepare(clock.instant().minusSeconds(5).plus(properties.applyDelay()));

        String session = post(rpc("initialize", "{}"), null).headers().firstValue("Mcp-Session-Id").orElseThrow();
        post(rpc("tools/list", "{}"), session);

        assertThat(due()).isBeforeOrEqualTo(clock.instant());
    }


    @Test
    @DisplayName("옛 연결이 되풀이하는 목록 요청과 이번 설치보다 먼저 연 연결은 반영 예정 시각을 당기지 않는다")
    void oldConnectionKeepsApplyDue() throws Exception {
        Instant dueAt = clock.instant().plusSeconds(10).plus(properties.applyDelay());
        prepare(dueAt);

        post(rpc("tools/list", "{}"), "s-1");
        post(rpc("initialize", "{}"), null);
        post(rpc("tools/list", "{}"), "s-1");

        assertThat(Duration.between(due(), dueAt).abs()).isLessThan(Duration.ofSeconds(1));
    }


    @Test
    @DisplayName("한 바인딩의 새 연결은 다른 바인딩의 반영 예정 시각을 당기지 않고, 떼면 남은 신호를 지운다")
    void signalsStayWithTheirBinding() throws Exception {
        Instant dueAt = clock.instant().minusSeconds(5).plus(properties.applyDelay());
        Long first = bindingId;
        prepare(dueAt);
        Agent other = agents.save(Agent.of("relay-" + UUID.randomUUID(), "검사", OTHER_PROFILE, "http://localhost", CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, owner.id()));
        Long second = bindings.save(ConnectorBinding.pending(other, connection, "remote", NOW)).id();
        bindingId = second;
        prepare(dueAt);

        bindingId = first;
        post(rpc("initialize", "{}"), null);
        bindingId = second;
        post(rpc("tools/list", "{}"), "s-1");
        assertThat(due()).as("다른 바인딩이 연 연결").isAfter(clock.instant());
        bindingId = first;
        post(rpc("tools/list", "{}"), "s-1");
        assertThat(due()).isBeforeOrEqualTo(clock.instant());
        bindingId = second;
        assertThat(due()).isAfter(clock.instant());

        post(rpc("initialize", "{}"), null);
        assertThat(openedBindings()).containsKey(second);
        new TransactionTemplate(transactionManager)
            .executeWithoutResult(status -> detachments.detach(bindings.findById(second).orElseThrow()));
        assertThat(openedBindings()).doesNotContainKey(second);
    }


    @Test
    @DisplayName("선언하지 않은 도구와 읽기 표시를 잃은 도구는 목록에 없고 불러도 원격에 닿지 않으며, 다음 쪽의 선언한 도구는 보이고 불린다")
    void onlyDeclaredToolsAreShownAndCalled(CapturedOutput output) throws Exception {
        catalog(2, READ_SEARCH, new ConnectorTool("read", "READ", "none", null, null), new ConnectorTool("write", "WRITE", "none", null, null));
        jdbc.update("UPDATE connector_connection SET relay_tools = ? WHERE id = ?", SNAPSHOT, connection.id());
        pages = List.of(tool("search", true) + "," + tool("added", true) + "," + tool("read", false), tool("write", false));

        JsonNode listed = json.readTree(post(rpc("tools/list", "{}"), "s-1").body()).path("result");
        seen.clear();
        List<String> refused = List.of(errorText(post(call("added", ticket(PROFILE)), "s-1")), errorText(post(call("read", ticket(PROFILE)), "s-1")));
        int withoutId = post("{\"jsonrpc\":\"2.0\",\"method\":\"tools/call\",\"params\":{\"name\":\"added\"}}", "s-1").statusCode();

        assertThat(listed.path("tools").findValuesAsString("name")).containsExactly("search", "write");
        assertThat(listed.has("nextCursor")).isFalse();
        assertThat(listed.toString()).doesNotContain("outputSchema");
        assertThat(refused).allSatisfy(text -> assertThat(text).contains("(tool_not_open)"));
        assertThat(withoutId).isEqualTo(400);
        assertThat(seen).isEmpty();
        assertThat(output.getAll()).contains("hides connector=" + REMOTE + " tool=read reason=not_read_only");
        assertThat(post(call("write", ticket(PROFILE)), "s-1").body()).contains("\"found\"");
        JsonNode stored = json.readTree(connections.findById(connection.id()).orElseThrow().relayTools());
        assertThat(stored.path("initialize")).isEqualTo(json.readTree(SNAPSHOT).path("initialize"));
        assertThat(stored.path("tools").path("tools").findValuesAsString("name")).containsExactly("search", "added", "read", "write");
        assertThat(stored.toString()).doesNotContain("outputSchema");
    }


    @Test
    @DisplayName("목록 요청을 거절하는 서버면 저장한 목록을 거르고, 뒤에 더한 선언은 다시 확인하지 않아도 보이고 불린다")
    void storedListFollowsTheCurrentDeclaration() throws Exception {
        locked = true;
        String stored = "{\"v\":1,\"initialize\":{\"protocolVersion\":\"2025-06-18\"},\"tools\":{\"tools\":[" + tool("search", true) + ","
            + tool("later", true) + "]}}";
        jdbc.update("UPDATE connector_connection SET relay_tools = ? WHERE id = ?", stored, connection.id());
        catalog(2, READ_SEARCH);
        String session = post(rpc("initialize", "{}"), null).headers().firstValue("Mcp-Session-Id").orElseThrow();

        String before = post(rpc("tools/list", "{}"), session).body();
        String refused = errorText(post(call("later", ticket(PROFILE)), session));
        catalog(2, READ_SEARCH, new ConnectorTool("later", "READ", "none", null, null));
        String after = post(rpc("tools/list", "{}"), session).body();
        String called = post(call("later", ticket(PROFILE)), session).body();

        assertThat(json.readTree(before).path("result").path("tools").findValuesAsString("name")).containsExactly("search");
        assertThat(refused).contains("(tool_not_open)");
        assertThat(json.readTree(after).path("result").path("tools").findValuesAsString("name")).containsExactly("search", "later");
        assertThat(before + after).doesNotContain("outputSchema");
        assertThat(called).contains("\"found\"");
    }


    @Test
    @DisplayName("중계가 목록을 기다리는 사이 연결 확인이 새 목록을 썼으면 먼저 받은 목록으로 덮지 않아 읽기 표시를 잃은 도구가 불리지 않는다")
    void olderRelayListDoesNotReplaceNewerCheck() throws Exception {
        catalog(2, READ_SEARCH);
        jdbc.update("UPDATE connector_connection SET relay_tools = ? WHERE id = ?", SNAPSHOT, connection.id());
        String newer = "{\"v\":1,\"initialize\":{\"protocolVersion\":\"2025-11-25\"},\"tools\":{\"tools\":[" + tool("search", false) + "]}}";
        pages = List.of(tool("search", true));
        beforeListing = () -> jdbc.update("UPDATE connector_connection SET relay_tools = ? WHERE id = ?", newer, connection.id());

        int status = post(rpc("tools/list", "{}"), "s-1").statusCode();
        String refused = errorText(post(call(ticket(PROFILE)), "s-1"));

        assertThat(status).isEqualTo(200);
        assertThat(json.readTree(connections.findById(connection.id()).orElseThrow().relayTools()).path("initialize"))
            .isEqualTo(json.readTree(newer).path("initialize"));
        assertThat(refused).contains("(tool_not_open)");
    }


    /** 앞서 저장한 목록이다. 저장할 때처럼 {@code outputSchema} 를 뺀다. */
    private void storedBefore(String... tools) {
        jdbc.update("UPDATE connector_connection SET relay_tools = ? WHERE id = ?",
            "{\"v\":1,\"initialize\":{\"protocolVersion\":\"before\"},\"tools\":{\"tools\":["
                + String.join(",", tools).replace("\"outputSchema\":{\"type\":\"object\"},", "") + "]}}",
            connection.id());
    }


    /** 다음 목록 요청 하나가 mine 을 받는다. 답하기 전에 그 사이의 일을 끝낸다. */
    private void nextListing(List<String> mine, Runnable meanwhile) {
        beforeListing = () -> {
            beforeListing = () -> {
            };
            meanwhile.run();
            pages = mine;
        };
    }


    private void relayLists(List<String> given) {
        pages = given;
        try {
            assertThat(post(rpc("tools/list", "{}"), "s-1").statusCode()).isEqualTo(200);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }


    private CurrentUser me() {
        return new CurrentUser(owner.id(), "relay-owner@example.com", "주인", 1L, UserRole.MEMBER);
    }


    private void verifies() {
        var real = new RemoteMcpProbe(transport);
        when(relayProbe.snapshot(any(), any(), isNull()))
            .thenAnswer(call -> real.snapshot(call.getArgument(0), call.getArgument(1), null));
        when(connector.call(any(), any(), any())).thenReturn(CallResult.success(json.createObjectNode()));
        when(connector.call(any(), any(), any(), any())).thenReturn(CallResult.success(json.createObjectNode()));
        when(connector.bindConnector(any(), any(), any(), any(), any(), anyBoolean(), any()))
            .thenReturn(new HermesConnectorClient.InstallResult(false, false));
        when(connector.readConnector(any(), any())).thenReturn(new HermesConnectorClient.ConnectorState(PROFILE, true, true,
            false, true, HermesConnectorClient.MODE_BIND, null, true, List.of()));
        when(connector.probe(any(), any())).thenReturn(new HermesConnectorClient.ProbeResult(true, List.of("search")));
    }


    private void check() {
        verifies();
        service.check(me(), REMOTE);
    }


    private String now() {
        return connections.findById(connection.id()).orElseThrow().relayTools();
    }


    private void closed(String as) throws Exception {
        seen.clear();
        assertThat(post(call(ticket(PROFILE)), "s-1").body()).as(as + " 저장된 목록: " + now()).contains("(tool_not_open)");
        assertThat(seen).as("원격에 간 요청").isEmpty();
    }


    private static final List<String> OPEN = List.of(tool("search", true));
    private static final List<String> LOST = List.of(tool("search", false));


    @Test
    @DisplayName("확인이 옛 목록을 받은 사이 중계가 새 목록을 쓰면 잃은 도구가 닫힌 채 확인이 READY 로 끝난다")
    void olderCheckListAfterNewerRelayStaysClosed() throws Exception {
        catalog(2, READ_SEARCH);
        storedBefore(OPEN.getFirst());
        nextListing(OPEN, () -> relayLists(LOST));
        check();
        closed("확인이 옛것");
        assertThat(connections.findById(connection.id()).orElseThrow().status()).isEqualTo(ConnectionStatus.READY);
    }


    @Test
    @DisplayName("중계가 옛 목록을 받은 사이 실제 확인이 새 목록을 쓰면 목록과 initialize 가 새것으로 남는다")
    void olderRelayListAfterRealCheckStaysClosed() throws Exception {
        catalog(2, READ_SEARCH);
        storedBefore(OPEN.getFirst(), tool("gone", true));
        nextListing(OPEN, () -> {
            pages = LOST;
            check();
        });
        assertThat(post(rpc("tools/list", "{}"), "s-1").statusCode()).isEqualTo(200);
        closed("중계가 옛것");
        assertThat(now()).contains("2025-06-18").doesNotContain("before");
    }


    @Test
    @DisplayName("중계 둘이 겹쳐 옛 목록을 받은 쪽이 늦게 끝나도 잃은 도구가 닫힌다")
    void olderRelayListAfterNewerRelayStaysClosed() throws Exception {
        catalog(2, READ_SEARCH);
        storedBefore(OPEN.getFirst(), tool("gone", true));
        nextListing(OPEN, () -> relayLists(LOST));
        assertThat(post(rpc("tools/list", "{}"), "s-1").statusCode()).isEqualTo(200);
        closed("중계 둘");
    }


    @Test
    @DisplayName("옛 목록이 저장된 것과 같으면 늦게 끝난 새 목록이 저장된다")
    void newerListAfterUnchangedOldListIsStored() throws Exception {
        catalog(2, READ_SEARCH);
        storedBefore(OPEN.getFirst());
        nextListing(LOST, () -> relayLists(OPEN));
        assertThat(post(rpc("tools/list", "{}"), "s-1").statusCode()).isEqualTo(200);
        closed("새것이 늦음");
    }


    @Test
    @DisplayName("저장된 것과 다른 옛 목록이 먼저 저장되고 새 목록을 받은 중계가 늦게 끝나도 잃은 도구가 닫힌다")
    void newerRelayListAfterOlderRelayStillCloses() throws Exception {
        catalog(2, READ_SEARCH);
        storedBefore(OPEN.getFirst(), tool("gone", true));
        nextListing(LOST, () -> relayLists(OPEN));
        assertThat(post(rpc("tools/list", "{}"), "s-1").statusCode()).isEqualTo(200);
        closed("새 중계가 늦음");
    }


    @Test
    @DisplayName("저장된 것과 다른 옛 목록을 중계가 먼저 저장하고 새 목록을 받은 확인이 늦게 끝나도 잃은 도구가 닫힌다")
    void newerCheckListAfterOlderRelayStillCloses() throws Exception {
        catalog(2, READ_SEARCH);
        storedBefore(OPEN.getFirst(), tool("gone", true));
        nextListing(LOST, () -> relayLists(OPEN));
        check();
        closed("새 확인이 늦음");
    }


    @Test
    @DisplayName("다시 등록이 옛 목록을 받은 사이 중계가 새 목록을 써도 잃은 도구가 닫힌다")
    void olderRegisterListAfterNewerRelayStaysClosed() throws Exception {
        catalog(2, READ_SEARCH);
        storedBefore(OPEN.getFirst());
        nextListing(OPEN, () -> relayLists(LOST));
        verifies();
        service.register(me(), REMOTE, Map.of("api_key", SECRET));
        closed("등록이 옛것");
    }


    @Test
    @DisplayName("닫힌 도구가 열렸다 다시 닫혀 저장된 글이 처음과 같아져도 그 전에 열린 목록을 받은 늦은 요청이 도구를 열지 않는다")
    void lateOpenListAfterReopenAndCloseStaysClosed() throws Exception {
        catalog(2, READ_SEARCH);
        storedBefore(LOST.getFirst());
        relayLists(LOST);
        nextListing(OPEN, () -> {
            relayLists(OPEN);
            relayLists(LOST);
        });
        assertThat(post(rpc("tools/list", "{}"), "s-1").statusCode()).isEqualTo(200);
        closed("열렸다 닫힘 뒤 늦은 중계");
    }


    @Test
    @DisplayName("다른 요청이 저장된 것과 같은 닫힌 목록을 받은 뒤에도 그 전에 열린 목록을 받은 늦은 확인이 도구를 열지 않는다")
    void lateOpenListAfterAnUnchangedClosedListStaysClosed() throws Exception {
        catalog(2, READ_SEARCH);
        storedBefore(LOST.getFirst());
        relayLists(LOST);
        nextListing(OPEN, () -> relayLists(LOST));
        check();
        closed("같은 닫힌 목록 뒤 늦은 확인");
    }


    @Test
    @DisplayName("겹친 두 요청이 같은 목록을 받으면 선언하지 않은 도구까지 그대로 남는다")
    void overlappingEqualListsKeepUndeclaredTools() throws Exception {
        catalog(2, READ_SEARCH);
        storedBefore(OPEN.getFirst());
        List<String> both = List.of(tool("search", true) + "," + tool("added", true));
        nextListing(both, () -> relayLists(both));
        assertThat(post(rpc("tools/list", "{}"), "s-1").statusCode()).isEqualTo(200);
        assertThat(json.readTree(now()).path("tools").path("tools").findValuesAsString("name")).containsExactly("search", "added");
    }


    @Test
    @DisplayName("목록이 없던 연결은 실제 확인이 처음 목록을 쓴다")
    void firstCheckStoresTheList() throws Exception {
        catalog(2, READ_SEARCH);
        jdbc.update("UPDATE connector_connection SET relay_tools = NULL WHERE id = ?", connection.id());
        pages = OPEN;
        check();
        assertThat(now()).contains("search");
        assertThat(post(call(ticket(PROFILE)), "s-1").body()).contains("found");
    }


    @MysqlCase(MysqlCase.Reason.COLLATION)
    @Test
    @DisplayName("저장된 글이 대소문자만 바뀌었어도 바뀐 것으로 보아 옛 목록으로 덮지 않는다")
    void listDifferingOnlyInCaseCountsAsChanged() throws Exception {
        catalog(2, READ_SEARCH);
        storedBefore(OPEN.getFirst());
        nextListing(List.of(tool("search", true) + "," + tool("added", true)), () -> storedBefore(tool("Search", true)));
        assertThat(post(rpc("tools/list", "{}"), "s-1").statusCode()).isEqualTo(200);
        closed("대소문자");
    }


    @Test
    @DisplayName("겹쳐서 닫힌 도구도 뒤에 혼자 받은 목록에 읽기 표시가 있으면 다시 열린다")
    void laterListingAloneRestoresTheTool() throws Exception {
        catalog(2, READ_SEARCH);
        storedBefore(OPEN.getFirst(), tool("gone", true));
        nextListing(LOST, () -> relayLists(OPEN));
        assertThat(post(rpc("tools/list", "{}"), "s-1").statusCode()).isEqualTo(200);

        relayLists(LOST);
        closed("혼자 받은 목록에 표시가 없음");
        relayLists(OPEN);

        assertThat(post(call(ticket(PROFILE)), "s-1").body()).contains("found");
    }


    /** 다른 요청이 주인 행을 잠근 채 새 목록을 쓰고, 그 잠금을 기다리는 요청을 본 뒤에 커밋한다. 잠근 뒤에 돌아온다. */
    private void heldWhileWriting(String tool) {
        CountDownLatch locked = new CountDownLatch(1);
        lockWaited = CompletableFuture.supplyAsync(() -> new TransactionTemplate(transactionManager).execute(status -> {
            users.findByIdForUpdate(owner.id()).orElseThrow();
            storedBefore(tool);
            locked.countDown();
            return ownerLockWaited();
        }), command -> Thread.ofPlatform().start(command));
        try {
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException ex) {
            throw new IllegalStateException(ex);
        }
    }


    /** 지금 트랜잭션이 쥔 주인 행의 잠금을 다른 요청이 기다리는지 본다. 10초 안에 보지 못하면 거짓이다. */
    private boolean ownerLockWaited() {
        boolean mysql = Boolean.TRUE.equals(jdbc.execute(
            (ConnectionCallback<Boolean>)held -> "MySQL".equals(held.getMetaData().getDatabaseProductName())));
        Long holder = jdbc.queryForObject(mysql ? "select connection_id()" : "select session_id()", Long.class);
        String waiting = mysql
            ? "select count(*) from performance_schema.data_lock_waits w"
                + " join performance_schema.data_locks l on l.engine_lock_id=w.requesting_engine_lock_id"
                + " join performance_schema.threads t on t.thread_id=w.blocking_thread_id"
                + " where l.object_schema=database() and l.object_name='app_user' and t.processlist_id=?"
            : "select count(*) from information_schema.sessions where blocker_id=?"
                + " and lower(executing_statement) like '%app_user%' and lower(executing_statement) like '%for update%'";
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (LockWaitQuery.count(jdbc, waiting, holder) > 0) {
                return true;
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
        }
        return false;
    }


    private void assertLockWaited() throws Exception {
        assertThat(lockWaited.get(20, TimeUnit.SECONDS)).as("다른 요청이 주인 행의 잠금을 실제로 기다렸다").isTrue();
    }


    private String column() {
        return jdbc.queryForObject("SELECT relay_tools FROM connector_connection WHERE user_id = ? AND connector_id = ?",
            String.class, owner.id(), REMOTE);
    }


    @Test
    @DisplayName("연결 행이 없던 사용자가 처음 등록하면 첫 목록이 DB 칸에 남는다")
    void firstRegistrationKeepsTheListInTheColumn() {
        catalog(2, READ_SEARCH);
        bindings.deleteById(bindingId);
        jdbc.update("DELETE FROM connector_connection WHERE id = ?", connection.id());
        pages = OPEN;
        verifies();
        service.register(me(), REMOTE, Map.of("api_key", SECRET));
        assertThat(column()).contains("search").contains("2025-06-18");
    }


    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @Test
    @DisplayName("중계가 잠금을 기다리는 사이 커밋된 새 목록을 보고 닫힌 도구를 열지 않는다")
    void relayWaitingForTheOwnerLockSeesTheNewerList() throws Exception {
        catalog(2, READ_SEARCH);
        storedBefore(OPEN.getFirst());
        nextListing(OPEN, () -> heldWhileWriting(LOST.getFirst()));
        assertThat(post(rpc("tools/list", "{}"), "s-1").statusCode()).isEqualTo(200);
        assertLockWaited();
        closed("잠금 뒤 중계");
    }


    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @Test
    @DisplayName("연결 확인이 잠금을 기다리는 사이 커밋된 새 목록을 보고 닫힌 도구를 열지 않는다")
    void checkWaitingForTheOwnerLockSeesTheNewerList() throws Exception {
        catalog(2, READ_SEARCH);
        storedBefore(OPEN.getFirst());
        nextListing(OPEN, () -> heldWhileWriting(LOST.getFirst()));
        check();
        assertLockWaited();
        closed("잠금 뒤 확인");
    }


    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @Test
    @DisplayName("다시 등록이 잠금을 기다리는 사이 커밋된 새 목록을 보고 닫힌 도구를 열지 않는다")
    void registrationWaitingForTheOwnerLockSeesTheNewerList() throws Exception {
        catalog(2, READ_SEARCH);
        storedBefore(OPEN.getFirst());
        nextListing(OPEN, () -> heldWhileWriting(LOST.getFirst()));
        verifies();
        service.register(me(), REMOTE, Map.of("api_key", SECRET));
        assertLockWaited();
        closed("잠금 뒤 등록");
    }


    @Test
    @DisplayName("중계가 목록을 기다리는 사이 해제하면 목록이 되살아나지 않는다")
    void lateRelayListDoesNotReviveAfterDisconnect() throws Exception {
        catalog(2, READ_SEARCH);
        storedBefore(OPEN.getFirst());
        verifies();
        when(connector.unbindConnector(any(), any(), any())).thenReturn(new HermesConnectorClient.InstallResult(false, false));
        nextListing(List.of(tool("search", true), tool("added", true)), () -> service.disconnect(me(), REMOTE));
        post(rpc("tools/list", "{}"), "s-1");
        assertThat(column()).isNull();
    }


    @Test
    @DisplayName("로그인도 읽기 표시도 없는 서버는 선언한 도구만 헤더 없이 부르고, 새 도구와 쓰기로 표시된 도구와 표식 없는 호출은 원격에 닿지 않는다")
    void openServerServesOnlyDeclaredUnmarkedTools() throws Exception {
        ConnectorTool search = unmarkedRead("search");
        when(connector.readCatalog()).thenReturn(List.of(new ConnectorManifest(
            REMOTE, "열린 원격", "", List.of(), null, "remote", 2, List.of(search, unmarkedRead("save")), List.of(), null, false, false,
            null, null, null, null, null, null, null, null, List.of(), List.of(), null, null, false, ConnectorTransport.REMOTE,
            new ConnectorRemote(server.url(), List.of(), true))));
        ConnectorCatalogTimes.expire();
        jdbc.update("UPDATE connector_connection SET relay_tools = ? WHERE id = ?", SNAPSHOT, connection.id());
        pages = List.of("{\"name\":\"search\",\"inputSchema\":{\"type\":\"object\"}},{\"name\":\"added\"},"
            + "{\"name\":\"save\",\"annotations\":{\"destructiveHint\":true}}");

        JsonNode listed = json.readTree(post(rpc("tools/list", "{}"), "s-1").body()).path("result");
        seen.clear();
        List<String> refused = List.of(errorText(post(call("added", ticket(PROFILE)), "s-1")), errorText(post(call("save", ticket(PROFILE)), "s-1")));
        String withoutTicket = errorText(post(rpc("tools/call", "{\"name\":\"search\",\"arguments\":{}}"), "s-1"));

        assertThat(listed.path("tools").findValuesAsString("name")).containsExactly("search");
        assertThat(refused).allSatisfy(text -> assertThat(text).contains("(tool_not_open)"));
        assertThat(withoutTicket).contains("(ticket)");
        assertThat(seen).isEmpty();
        assertThat(post(call("search", ticket(PROFILE)), "s-1").body()).contains("\"found\"");
        assertThat(seen).extracting(Seen::auth).containsOnlyNulls();
        assertThat(seen.getFirst().body().path("params").path("arguments").has("_fos_credential")).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_log WHERE user_id = ?", Long.class, owner.id()))
            .as("꺼낸 값이 없으면 값을 꺼냈다고 적지 않는다").isZero();
        locked = true;
        assertThat(errorText(post(call("search", ticket(PROFILE)), "s-1"))).as("넣은 값이 없어 다시 연결하라고 하지 않는다")
            .contains("(service_refused)").contains("조금 뒤").doesNotContain("다시 연결");
    }


    /** 서버의 표시가 없어도 읽기로 열라고 선언한 도구다. */
    private static ConnectorTool unmarkedRead(String name) {
        return new ConnectorTool(name, "READ", "none", null, null, List.of(), null, Map.of(), null, null, null, false, false, false,
            false, List.of(), null, null, true);
    }


    private static String tool(String name, boolean readOnly) {
        return "{\"name\":\"" + name + "\",\"inputSchema\":{\"type\":\"object\"},\"outputSchema\":{\"type\":\"object\"},"
            + "\"annotations\":{\"readOnlyHint\":" + readOnly + "}}";
    }


    @SuppressWarnings("unchecked")
    private Map<Long, Instant> openedBindings() {
        RelayConnectSignals target = AopTestUtils.getTargetObject(signals);
        return (Map<Long, Instant>)ReflectionTestUtils.getField(target, "opened");
    }


    private void prepare(Instant dueAt) {
        ConnectorBinding binding = bindings.findById(bindingId).orElseThrow();
        binding.pending(NOW);
        binding.scheduleApply(dueAt);
        bindings.saveAndFlush(binding);
    }


    private Instant due() {
        return bindings.findById(bindingId).orElseThrow().applyDueAt();
    }


    private void answer(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        String auth = exchange.getRequestHeaders().getFirst("Authorization");
        String session = exchange.getRequestHeaders().getFirst("Mcp-Session-Id");
        JsonNode body = "POST".equals(method) ? json.readTree(exchange.getRequestBody().readAllBytes()) : null;
        seen.add(new Seen(body == null ? method : body.path("method").asString(), session, auth, body));
        if (redirecting) {
            exchange.getResponseHeaders().add("Location", "http://127.0.0.1:1/elsewhere");
            reply(exchange, 302, null, "");
            return;
        }
        if (forbidden) {
            reply(exchange, 403, "application/json", "{}");
            return;
        }
        String rpc = body == null ? "" : body.path("method").asString();
        if ("server/discover".equals(rpc) || (locked && auth == null) || (auth != null && !auth.equals("Bearer " + SECRET))) {
            exchange.getResponseHeaders().add("WWW-Authenticate", "Bearer resource_metadata=\"http://127.0.0.1/meta\"");
            reply(exchange, 401, "application/json", "{\"error\":\"unauthorized\"}");
            return;
        }
        exchange.getResponseHeaders().add("Mcp-Session-Id", "s-1");
        String id = body == null || !body.has("id") ? null : json.writeValueAsString(body.get("id"));
        switch (rpc) {
            case "initialize" -> reply(exchange, 200, "application/json", "{\"jsonrpc\":\"2.0\",\"id\":" + id
                + ",\"result\":{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{\"tools\":{}}}}");
            case "tools/list" -> {
                beforeListing.run();
                int page = body.path("params").path("cursor").asInt(0);
                reply(exchange, 200, "application/json", "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"result\":{\"tools\":["
                    + pages.get(page) + "]" + (page + 1 < pages.size() ? ",\"nextCursor\":\"" + (page + 1) + "\"" : "") + "}}");
            }
            case "tools/call" -> {
                String result = "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"found\"}]}}";
                if (locked) {
                    reply(exchange, 200, "application/json", result);
                } else {
                    reply(exchange, 200, "text/event-stream", "event: message\ndata: " + result + "\n\n");
                }
            }
            default -> reply(exchange, "DELETE".equals(method) ? 200 : 202, null, "");
        }
    }


    private static void reply(HttpExchange exchange, int status, String type, String text) throws IOException {
        if (type != null) {
            exchange.getResponseHeaders().add("Content-Type", type);
        }
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }


    /** 주인의 실행에 묶인 표식이다. 판정 경로의 확인은 ConnectorCredentialsTest 가 본다. */
    private String ticket(String profile) {
        return credentials.issue(new CredentialGrant(1L, connection.id(), REMOTE, owner.id(), profile, root, root, "call-1"));
    }


    private String errorText(HttpResponse<String> response) {
        JsonNode result = json.readTree(response.body()).path("result");
        assertThat(result.path("isError").asBoolean()).as("응답: %s", response.body()).isTrue();
        return result.path("content").get(0).path("text").asString();
    }


    private HttpResponse<String> post(String body, String session) throws Exception {
        return client.send(request(session).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }


    private HttpRequest.Builder request(String session) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + relayPath()))
            .header("Accept", "application/json, text/event-stream");
        return session == null ? builder : builder.header("Mcp-Session-Id", session);
    }


    private String relayPath() {
        return URI.create(relayTokens.relayUrl(bindingId).orElseThrow()).getPath();
    }


    private static String rpc(String method, String params) {
        return "{\"jsonrpc\":\"2.0\",\"id\":\"" + UUID.randomUUID() + "\",\"method\":\"" + method + "\",\"params\":" + params + "}";
    }


    private static String call(String ticket) {
        return call("search", ticket);
    }


    private static String call(String tool, String ticket) {
        return rpc("tools/call", "{\"name\":\"" + tool + "\",\"arguments\":{\"q\":\"a\",\"_fos_credential\":\"" + ticket + "\"}}");
    }

}
