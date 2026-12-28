package com.bifos.assistant.connector.secret;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.connection.domain.ConnectionAuth;
import com.bifos.assistant.connector.connection.domain.ConnectionFields;
import com.bifos.assistant.connector.connection.domain.ConnectionSecrets.OAuthGrant;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorRelayTokens;
import com.bifos.assistant.connector.connection.infra.ConnectorSecretStore;
import com.bifos.assistant.connector.oauth.application.service.ConnectorOAuthApps;
import com.bifos.assistant.connector.oauth.application.service.ConnectorOAuthTokens;
import com.bifos.assistant.connector.secret.application.ConnectorCredentials;
import com.bifos.assistant.connector.secret.application.dto.CredentialGrant;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesConnectorOAuthClient;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Grant;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Outcome;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Token;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorOAuthDeclaration;
import com.bifos.assistant.hermes.domain.ConnectorOAuthDeclaration.AppScope;
import com.bifos.assistant.hermes.domain.ConnectorRemote;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.hermes.domain.ConnectorTransport;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ConnectorCatalogTimes;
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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 단추로 연결한 원격 플러그인의 중계를 실제 HTTP 로 본다(docs/features/connectors/google-drive/design.md 의 「토큰 넣기와 갱신」).
 *
 * <p>대역 원격 서버는 정해 둔 토큰만 받는다. 실제 제공자에는 닿지 않고 갱신은 대시보드 대역이 답한다.
 */
@BackendIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
@OverrideProperties("assistant.browser.gateway-base-url=http://cp.example.test/internal/browser-gateway")
class ConnectorRelayOAuthTest {
    private static final String REMOTE = "remote-files";
    private static final String OLD = "access-token-for-test-old";
    private static final String NEW = "access-token-for-test-new";
    private static final String OTHER_TOKEN = "access-token-for-test-other";
    private static final String BROKEN = "access-token-for-test-broken";
    private static final String REFRESH = "refresh-token-for-test-1";
    private static final String LISTED = "{\"tools\":[{\"name\":\"search\",\"annotations\":{\"readOnlyHint\":true}},{\"name\":\"create\"},"
        + "{\"name\":\"undeclared\"}]}";
    private static final String CLIENT_SECRET = "client-secret-for-test-123";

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
    ConnectorOAuthApps apps;

    @Autowired
    ConnectorOAuthTokens tokens;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    HermesConnectorOAuthClient oauth;

    @Autowired
    Clock clock;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    /** 대역 원격 서버가 받은 요청의 메서드와 인증 헤더다. */
    private final List<String> seen = new CopyOnWriteArrayList<>();
    private final List<String> toolSelections = new CopyOnWriteArrayList<>();
    private final Set<String> accepted = ConcurrentHashMap.newKeySet();
    /** 0 이 아니면 대역 원격 서버가 도구 호출에 이 상태로 답한다. 본문은 성공한 도구 결과다. */
    private volatile int callStatus;
    /** 대역 원격 서버가 도구 호출을 받은 뒤 답을 끊는 방식이다. */
    private volatile Cut cut = Cut.NONE;
    /** 마지막 도구 호출의 인자다. */
    private volatile String arguments;
    private HttpServer remote;
    private Linked owner;


    /** 도구를 실행한 뒤 답이 오지 않는 모양이다. */
    private enum Cut {
        NONE,
        /** 답의 머리도 없이 연결을 닫는다 */
        BEFORE_HEAD,
        /** 본문을 쓰다 만다 */
        MID_BODY,
        /** 도구의 답이 없는 이벤트만 보내고 스트림을 끝낸다 */
        NO_MESSAGE,
        /** 본문을 쓰다 멈추고 연결은 열어 둔다 */
        STALL
    }

    /** 한 사용자의 연결과 바인딩, 진행 중인 실행이다. */
    private record Linked(AppUser user, String profile, String root, ConnectorConnection connection, long bindingId) {
    }


    @BeforeEach
    void setUp() throws IOException {
        ConnectorCatalogTimes.expire();
        remote = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        remote.createContext("/mcp", this::answer);
        remote.start();
        when(connector.readCatalog()).thenReturn(List.of(new ConnectorManifest(
            REMOTE, "원격 파일", "", List.of(), "search", "remote", 2,
            List.of(new ConnectorTool("search", "READ", "none", "찾기", null), new ConnectorTool("create", "WRITE", "required", "만들기", null)),
            List.of(), null, false, false, null, null, null, null, null, null, null,
            new ConnectorOAuthDeclaration("google", AppScope.SHARED, List.of(), "https://accounts.example.test/settings", null),
            List.of(), List.of(), null, null, false, ConnectorTransport.REMOTE,
            new ConnectorRemote("http://127.0.0.1:" + remote.getAddress().getPort() + "/mcp",
                List.of(new ConnectorRemote.Header("X-MCP-Tools", null, null, "search,create"))))));
        owner = linked("relay-oauth-owner");
        apps.save(REMOTE, "example-client", CLIENT_SECRET, null, owner.user().id());
        accepted.add(NEW);
    }


    @AfterEach
    void tearDown() {
        remote.stop(0);
    }


    @Test
    @DisplayName("목록에는 토큰을 넣지 않고, 도구 호출에만 새로 받은 토큰을 넣으며 유효한 동안 다시 받지 않는다")
    void sendsTheTokenOnlyWithToolCalls(CapturedOutput output) throws Exception {
        refreshAnswers(owner, NEW);

        String listed = post(owner, rpc("tools/list", "{}"));
        String first = call(owner, "search");
        String second = call(owner, "create");

        assertThat(first).contains("done");
        assertThat(second).contains("done");
        assertThat(seen).containsExactly("tools/list null", "tools/call Bearer " + NEW, "tools/call Bearer " + NEW);
        assertThat(toolSelections).containsExactly("search,create", "search,create", "search,create");
        verify(oauth, times(1)).refresh(eq(owner.connection().vault()), eq(REMOTE), any(), eq(REFRESH));
        assertThat(tokens.openedRecently(owner.connection().id())).as("중계는 토큰 통로를 열지 않는다").isFalse();
        assertThat(listed + first + second + output.getAll()).doesNotContain(NEW, REFRESH, CLIENT_SECRET);
    }


    @Test
    @DisplayName("선언하지 않은 도구는 목록에 없고, 부르면 토큰을 받거나 원격 서버에 보내지 않고 거절한다")
    void undeclaredToolNeverTakesAToken() throws Exception {
        String listed = post(owner, rpc("tools/list", "{}"));

        assertThat(errorText(call(owner, "undeclared"))).contains("(tool_not_open)");

        assertThat(listed).contains("search", "create").doesNotContain("undeclared");
        assertThat(seen).containsExactly("tools/list null");
        verify(oauth, never()).refresh(any(), any(), any(), any());
    }


    @Test
    @DisplayName("읽기 도구가 401 을 받으면 만료 전이어도 토큰을 새로 받아 한 번 다시 부른다")
    void readIsRetriedOnceWithARenewedToken(CapturedOutput output) throws Exception {
        refreshAnswers(owner, OLD, NEW);

        String called = call(owner, "search");

        assertThat(called).contains("done");
        assertThat(seen).containsExactly("tools/call Bearer " + OLD, "tools/call Bearer " + NEW);
        assertThat(status(owner)).isEqualTo(ConnectionStatus.READY);
        assertThat(called + output.getAll()).doesNotContain(OLD, NEW, REFRESH);
    }


    @Test
    @DisplayName("새 토큰도 401 이면 더 부르지 않고 다시 연결하라고 답한다")
    void secondRejectionStops() throws Exception {
        accepted.clear();
        refreshAnswers(owner, OLD, NEW);

        assertThat(errorText(call(owner, "search"))).contains("(credential_rejected)").contains("다시 연결해 달라고");

        assertThat(seen).containsExactly("tools/call Bearer " + OLD, "tools/call Bearer " + NEW);
        verify(oauth, times(2)).refresh(any(), eq(REMOTE), any(), any());
    }


    @Test
    @DisplayName("쓰기 도구가 401 을 받으면 토큰만 새로 받고 다시 보내지 않으며, 실행됐는지 먼저 확인하라고 답한다")
    void writeIsNeverSentTwice() throws Exception {
        refreshAnswers(owner, OLD, NEW);

        String text = errorText(call(owner, "create"));

        assertThat(text).contains("(unconfirmed)").contains("실행됐는지 확인하지 못했다").contains("먼저 읽어 보고");
        assertThat(seen).containsExactly("tools/call Bearer " + OLD);
        assertThat(call(owner, "create")).contains("done");
        assertThat(seen).last().isEqualTo("tools/call Bearer " + NEW);
        verify(oauth, times(2)).refresh(any(), eq(REMOTE), any(), any());
    }


    @Test
    @DisplayName("쓰기의 답이 끊기거나 멈추거나 서비스가 5xx 로 답하면 다시 보내지 않고, 실행됐는지 모르니 읽어 확인하고 사용자에게 물으라고 답한다")
    void lostWriteAnswerIsUnknownAndNeverResent() throws Exception {
        refreshAnswers(owner, NEW);
        for (Cut each : List.of(Cut.BEFORE_HEAD, Cut.MID_BODY, Cut.NO_MESSAGE, Cut.STALL)) {
            cut = each;
            seen.clear();
            assertUnanswered(errorText(call(owner, "create")));
            assertThat(seen).as("%s", each).containsExactly("tools/call Bearer " + NEW);
        }
        cut = Cut.NONE;
        callStatus = 503;
        seen.clear();
        assertUnanswered(errorText(call(owner, "create")));
        assertThat(seen).hasSize(1);
    }


    @Test
    @DisplayName("쓰기의 헤더 값이 틀려 보내지 못하면 읽기와 같이 502 로 답하고, 그 값을 답과 로그에 남기지 않는다")
    void brokenHeaderValueOfAWriteIsNeverLogged(CapturedOutput output) throws Exception {
        refreshAnswers(owner, BROKEN + "\n");

        HttpResponse<String> read = send(owner, toolCall("search", ticket(owner)));
        HttpResponse<String> write = send(owner, toolCall("create", ticket(owner)));

        assertThat(read.statusCode()).isEqualTo(502);
        assertThat(write.statusCode()).isEqualTo(502);
        assertThat(seen).isEmpty();
        assertThat(read.body() + write.body() + output.getAll()).doesNotContain(BROKEN);
    }


    private static void assertUnanswered(String text) {
        assertThat(text).contains("(unanswered)").contains("실행됐는지 모른다").contains("스스로 다시 부르지 않는다").contains("다시 할지 묻고");
    }


    @Test
    @DisplayName("쓰기의 여러 줄은 받은 순서와 모양 그대로 한 번에 간다")
    void writeKeepsItsRows() throws Exception {
        refreshAnswers(owner, NEW);
        String rows = "[[\"1\",\"사과\",3],[\"2\",\"배\",4],[\"3\",\"감\",5],[\"4\",\"귤\",6],[\"5\",\"포도\",7]]";

        String body = post(owner, rpc("tools/call", "{\"name\":\"create\",\"arguments\":{\"values\":" + rows + ",\"_fos_credential\":\""
            + ticket(owner) + "\"}}"));

        assertThat(body).contains("done");
        assertThat(json.readTree(arguments)).isEqualTo(json.readTree("{\"values\":" + rows + "}"));
        assertThat(seen).hasSize(1);
    }


    @Test
    @DisplayName("쓰기 도구가 401 을 받고 갱신도 실패하면, 다시 부르라고만 답하지 않고 실행됐는지 먼저 확인하라고 답한다")
    void failedRenewalAfterAWriteStaysUnconfirmed() throws Exception {
        when(oauth.refresh(any(), eq(REMOTE), any(), any())).thenReturn(granted(OLD))
            .thenReturn(Grant.failed(Outcome.UNAVAILABLE)).thenReturn(Grant.failed(Outcome.GRANT_REVOKED));

        String unavailable = errorText(call(owner, "create"));
        String revoked = errorText(call(owner, "create"));

        assertThat(unavailable).contains("(unconfirmed_unavailable)").contains("먼저 읽어 보고").doesNotContain("토큰은 새로 받았다");
        assertThat(revoked).contains("(unconfirmed_reconnect_required)").contains("실행됐는지 모른다").contains("다시 연결해 달라고");
        assertThat(seen).containsExactly("tools/call Bearer " + OLD, "tools/call Bearer " + OLD);
    }


    @Test
    @DisplayName("403 은 본문이 성공 모양이어도 거절로 답하고, 토큰을 새로 받거나 연결 상태를 바꾸지 않는다")
    void forbiddenKeepsTheTokenAndTheConnection() throws Exception {
        callStatus = 403;
        refreshAnswers(owner, NEW);

        String text = errorText(call(owner, "search"));

        assertThat(text).contains("(forbidden)").contains("사용 한도").doesNotContain("다시 연결");
        assertThat(seen).hasSize(1);
        verify(oauth, times(1)).refresh(any(), eq(REMOTE), any(), any());
        assertThat(status(owner)).isEqualTo(ConnectionStatus.READY);
        assertThat(tokens.current(owner.connection().id())).isPresent();
    }


    @Test
    @DisplayName("서비스가 갱신을 거절하면 원격 서버에 보내지 않고 다시 연결 필요로 바꾸며, 잠깐의 갱신 실패는 연결을 그대로 둔다")
    void refreshFailuresNeverReachTheRemote() throws Exception {
        when(oauth.refresh(any(), eq(REMOTE), any(), any()))
            .thenReturn(Grant.failed(Outcome.UNAVAILABLE)).thenReturn(Grant.failed(Outcome.GRANT_REVOKED));

        assertThat(errorText(call(owner, "search"))).contains("(unavailable)").doesNotContain("다시 연결");
        assertThat(status(owner)).isEqualTo(ConnectionStatus.READY);
        assertThat(errorText(call(owner, "search"))).contains("(reconnect_required)");

        assertThat(seen).isEmpty();
        assertThat(connections.findById(owner.connection().id()).orElseThrow().fields().auth().reconnectRequired()).isTrue();
    }


    @Test
    @DisplayName("401 뒤 갱신이 거절되면 다시 보내지 않고 다시 연결 필요로 답한다")
    void rejectedRenewalAsksToReconnect() throws Exception {
        when(oauth.refresh(any(), eq(REMOTE), any(), any())).thenReturn(granted(OLD)).thenReturn(Grant.failed(Outcome.GRANT_REVOKED));

        assertThat(errorText(call(owner, "search"))).contains("(reconnect_required)");

        assertThat(seen).containsExactly("tools/call Bearer " + OLD);
    }


    @Test
    @DisplayName("두 사용자의 호출은 저마다 자기 연결의 토큰으로 가고, 남의 표식으로는 부르지 못한다")
    void usersNeverShareTokens() throws Exception {
        Linked other = linked("relay-oauth-other");
        accepted.add(OTHER_TOKEN);
        refreshAnswers(owner, NEW);
        refreshAnswers(other, OTHER_TOKEN);

        call(owner, "search");
        call(other, "search");
        String crossed = post(other, toolCall("search", ticket(owner)));

        assertThat(seen).containsExactly("tools/call Bearer " + NEW, "tools/call Bearer " + OTHER_TOKEN);
        assertThat(errorText(crossed)).contains("(connection_mismatch)");
    }


    @Test
    @DisplayName("해제한 연결의 중계 주소는 404 이고 토큰을 새로 받지 않는다")
    void disconnectedRelayIsGone() throws Exception {
        String ticket = ticket(owner);
        jdbc.update("UPDATE connector_connection SET status = 'DISCONNECTED' WHERE id = ?", owner.connection().id());

        assertThat(send(owner, toolCall("search", ticket)).statusCode()).isEqualTo(404);

        assertThat(seen).isEmpty();
        verify(oauth, never()).refresh(any(), any(), any(), any());
    }


    private Linked linked(String profile) {
        AppUser user = users.save(AppUser.of(profile + "@example.com", "사용자", 1L, UserRole.ADMIN));
        Agent agent = agents.save(Agent.of("relay-" + UUID.randomUUID(), "검사", profile, "http://localhost", CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, user.id()));
        String root = "fos-" + UUID.randomUUID();
        Instant now = clock.instant();
        executions.save(AgentExecution.builder().userId(user.id()).agentId(agent.id()).conversationId(7L).profileName(profile)
            .hermesSessionId(root).costMode(CostMode.SUBSCRIPTION).status(ExecutionStatus.RUNNING).startedAt(now).build());
        ConnectorConnection connection = transactions.execute(status -> {
            ConnectorConnection created = ConnectorConnection.pending(user.id(), REMOTE, now);
            created.connected(new ConnectionFields(Map.of(), Map.of(), new ConnectionAuth("google", false)), now);
            ConnectorConnection saved = connections.saveAndFlush(created);
            secrets.seal(saved, Map.of(), new OAuthGrant("google", REFRESH, List.of()));
            return saved;
        });
        ConnectorBinding binding = ConnectorBinding.pending(agent, connection, "remote", now);
        binding.ready(now);
        jdbc.update("UPDATE connector_connection SET relay_tools = ? WHERE id = ?",
            "{\"v\":1,\"initialize\":{},\"tools\":" + LISTED + "}", connection.id());
        return new Linked(user, profile, root, connection, bindings.save(binding).id());
    }


    private ConnectionStatus status(Linked linked) {
        return connections.findById(linked.connection().id()).orElseThrow().status();
    }


    private void refreshAnswers(Linked linked, String... values) {
        var stubbing = when(oauth.refresh(eq(linked.connection().vault()), eq(REMOTE), any(), any()));
        for (String value : values) {
            stubbing = stubbing.thenReturn(granted(value));
        }
    }


    private Grant granted(String value) {
        return new Grant(new Token(Outcome.OK, value, clock.instant().plus(Duration.ofHours(1))), REFRESH, List.of());
    }


    private void answer(HttpExchange exchange) throws IOException {
        JsonNode body = json.readTree(exchange.getRequestBody().readAllBytes());
        String method = body.path("method").asString();
        String auth = exchange.getRequestHeaders().getFirst("Authorization");
        toolSelections.add(exchange.getRequestHeaders().getFirst("X-MCP-Tools"));
        seen.add(method + " " + auth);
        boolean call = "tools/call".equals(method);
        if (call) {
            arguments = body.path("params").path("arguments").toString();
        }
        if (call && cut != Cut.NONE) {
            cutAnswer(exchange);
            return;
        }
        boolean known = auth != null && accepted.contains(auth.substring("Bearer ".length()));
        int status = !call ? 200 : callStatus != 0 ? callStatus : known ? 200 : 401;
        String result = call ? "{\"content\":[{\"type\":\"text\",\"text\":\"done\"}]}" : LISTED;
        byte[] bytes = ("{\"jsonrpc\":\"2.0\",\"id\":" + json.writeValueAsString(body.get("id")) + ",\"result\":" + result + "}")
            .getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }


    private void cutAnswer(HttpExchange exchange) throws IOException {
        if (cut != Cut.BEFORE_HEAD) {
            boolean events = cut == Cut.NO_MESSAGE;
            byte[] part = (events ? "event: ping\n\n" : "{\"jsonrpc\":\"2.0\",").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", events ? "text/event-stream" : "application/json");
            exchange.sendResponseHeaders(200, events ? part.length : part.length + 100L);
            exchange.getResponseBody().write(part);
            exchange.getResponseBody().flush();
        }
        if (cut == Cut.STALL) {
            return;
        }
        exchange.close();
    }


    private String errorText(String body) {
        JsonNode result = json.readTree(body).path("result");
        assertThat(result.path("isError").asBoolean()).as("응답: %s", body).isTrue();
        return result.path("content").get(0).path("text").asString();
    }


    private String ticket(Linked linked) {
        return credentials.issue(new CredentialGrant(1L, linked.connection().id(), REMOTE, linked.user().id(), linked.profile(),
            linked.root(), linked.root(), "call-1"));
    }


    private String call(Linked linked, String tool) throws Exception {
        return post(linked, toolCall(tool, ticket(linked)));
    }


    private String post(Linked linked, String body) throws Exception {
        HttpResponse<String> response = send(linked, body);
        assertThat(response.statusCode()).isEqualTo(200);
        return response.body();
    }


    private HttpResponse<String> send(Linked linked, String body) throws Exception {
        String path = URI.create(relayTokens.relayUrl(linked.bindingId()).orElseThrow()).getPath();
        return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Accept", "application/json, text/event-stream").header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }


    private static String toolCall(String tool, String ticket) {
        return rpc("tools/call", "{\"name\":\"" + tool + "\",\"arguments\":{\"_fos_credential\":\"" + ticket + "\"}}");
    }


    private static String rpc(String method, String params) {
        return "{\"jsonrpc\":\"2.0\",\"id\":\"" + UUID.randomUUID() + "\",\"method\":\"" + method + "\",\"params\":" + params + "}";
    }
}
