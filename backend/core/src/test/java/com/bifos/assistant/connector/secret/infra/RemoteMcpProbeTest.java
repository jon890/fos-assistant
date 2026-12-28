package com.bifos.assistant.connector.secret.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.bifos.assistant.hermes.domain.ConnectorField;
import com.bifos.assistant.hermes.domain.ConnectorCallConstraints;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorRemote;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.hermes.domain.ConnectorTransport;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 마지막 목록 받기를 대역 원격 서버로 본다(docs/features/platform/user-secret-store/design.md 의 「PR3 원격 중계」). */
@ExtendWith(OutputCaptureExtension.class)
class RemoteMcpProbeTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SECRET = "synthetic-remote-key-01";

    private final RemoteMcpProbe probe = new RemoteMcpProbe(new RemoteMcpTransport());
    private final List<String> seen = new CopyOnWriteArrayList<>();
    private HttpServer server;


    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }


    @Test
    @DisplayName("헤더 틀에 값을 넣어 initialize 와 tools/list 를 받고, SSE 응답과 다음 쪽을 읽으며 session 을 닫는다")
    void snapshotReadsJsonSseAndPages(CapturedOutput output) throws IOException {
        start(request -> switch (request.path("method").asString("")) {
            case "initialize" -> new Answer(200, "application/json", "{\"jsonrpc\":\"2.0\",\"id\":\"fos-relay-initialize\","
                + "\"result\":{\"protocolVersion\":\"2025-03-26\",\"capabilities\":{\"tools\":{}}}}");
            case "tools/list" -> request.path("params").has("cursor")
                ? new Answer(200, "text/event-stream", "event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":\"fos-relay-tools-1\","
                    + "\"result\":{\"tools\":[{\"name\":\"b\"}]}}\n\n")
                : new Answer(200, "application/json", "{\"jsonrpc\":\"2.0\",\"id\":\"fos-relay-tools-0\","
                    + "\"result\":{\"tools\":[{\"name\":\"a\"}],\"nextCursor\":\"next\"}}");
            default -> new Answer(202, null, "");
        });

        Optional<String> snapshot = probe.snapshot(manifest(), Map.of("api_key", SECRET), null);

        assertThat(snapshot).isPresent();
        JsonNode read = JSON.readTree(snapshot.get());
        assertThat(read.path("v").asInt()).isEqualTo(1);
        assertThat(read.path("initialize").path("protocolVersion").asString()).isEqualTo("2025-03-26");
        assertThat(read.path("tools").path("tools").findValuesAsString("name")).containsExactly("a", "b");
        assertThat(read.path("tools").has("nextCursor")).isFalse();
        assertThat(snapshot.get()).doesNotContain(SECRET);
        assertThat(seen).allSatisfy(line -> assertThat(line).contains("auth=Bearer " + SECRET));
        assertThat(seen).anySatisfy(line -> assertThat(line).startsWith("DELETE session=s-1"));
        assertThat(seen).anySatisfy(line -> assertThat(line).contains("version=2025-03-26"));
        assertThat(output).contains("lacks 1 declared tools: [gone]").doesNotContain(SECRET);
    }


    @Test
    @DisplayName("단추 연결의 토큰은 선언한 헤더에 더해 Authorization 으로 보내고 로그와 결과에 남기지 않는다")
    void snapshotSendsTheAccessToken(CapturedOutput output) throws IOException {
        start(request -> "initialize".equals(request.path("method").asString(""))
            ? new Answer(200, "application/json", "{\"jsonrpc\":\"2.0\",\"id\":\"fos-relay-initialize\",\"result\":{\"capabilities\":{}}}")
            : new Answer(200, "application/json", "{\"jsonrpc\":\"2.0\",\"id\":\"fos-relay-tools-0\",\"result\":{\"tools\":[{\"name\":\"a\"}]}}"));

        Optional<String> snapshot = probe.snapshot(manifest(List.of(), new ConnectorRemote(remote().url(), List.of())), Map.of(), SECRET);

        assertThat(snapshot).hasValueSatisfying(text -> assertThat(text).doesNotContain(SECRET));
        assertThat(seen).isNotEmpty().allSatisfy(line -> assertThat(line).contains("auth=Bearer " + SECRET));
        assertThat(output).doesNotContain(SECRET);
    }


    @Test
    @DisplayName("프로필 파일 제한이 있으면 연결 확인 때 읽은 계정 이름을 relay_tools 스냅샷에 보관한다")
    void snapshotStoresVerifiedAccountLogin() throws IOException {
        start(request -> switch (request.path("method").asString("")) {
            case "initialize" -> new Answer(200, "application/json", "{\"jsonrpc\":\"2.0\",\"id\":\"fos-relay-initialize\",\"result\":{\"capabilities\":{}}}");
            case "tools/list" -> new Answer(200, "application/json", "{\"jsonrpc\":\"2.0\",\"id\":\"fos-relay-tools-0\",\"result\":{\"tools\":["
                + "{\"name\":\"get_me\",\"annotations\":{\"readOnlyHint\":true}},{\"name\":\"write_profile\"}]}}");
            case "tools/call" -> new Answer(200, "application/json", "{\"jsonrpc\":\"2.0\",\"id\":\"fos-relay-account\","
                + "\"result\":{\"structuredContent\":{\"login\":\"sample-user\"}}}");
            default -> new Answer(202, null, "");
        });
        ConnectorCallConstraints constraints = new ConnectorCallConstraints(true, Map.of(), Map.of(), List.of(),
            List.of("owner", "repo", "path", "branch", "content", "message", "sha", "allow_symlink_write"),
            new ConnectorCallConstraints.ProfileFile("get_me", "login", "owner", "repo", "path", List.of("README.md", "agent-usage.svg")));
        ConnectorTool file = new ConnectorTool("write_profile", "WRITE", "none", null, null, List.of(), null, Map.of(), null,
            null, null, false, false, false, false, List.of(), null, null, constraints);
        ConnectorManifest manifest = new ConnectorManifest("remote-notes", "원격 메모", "", List.of(), null, "remote", 2,
            List.of(new ConnectorTool("get_me", "READ", "none", null, null), file), List.of(), null, false, false, null, null,
            null, null, null, null, null, null, List.of(), List.of(), null, null, false, ConnectorTransport.REMOTE, remote());

        Optional<String> snapshot = probe.snapshot(manifest, Map.of("api_key", SECRET), null);

        assertThat(snapshot).hasValueSatisfying(text -> assertThat(JSON.readTree(text).path("account_login").asString()).isEqualTo("sample-user"));
    }


    @ParameterizedTest
    @ValueSource(strings = {"[]", "[{\"name\":\"other\"}]"})
    @DisplayName("받은 목록이 비었거나 선언한 도구가 하나도 없으면 빈 값이다")
    void snapshotNeedsADeclaredTool(String tools, CapturedOutput output) throws IOException {
        start(request -> "initialize".equals(request.path("method").asString(""))
            ? new Answer(200, "application/json", "{\"jsonrpc\":\"2.0\",\"id\":\"fos-relay-initialize\",\"result\":{\"capabilities\":{}}}")
            : new Answer(200, "application/json", "{\"jsonrpc\":\"2.0\",\"id\":\"fos-relay-tools-0\",\"result\":{\"tools\":" + tools + "}}"));

        assertThat(probe.snapshot(manifest(), Map.of("api_key", SECRET), null)).isEmpty();

        assertThat(output).contains("relay snapshot failed: no_declared_tools").doesNotContain(SECRET);
    }


    @Test
    @DisplayName("원격 서버가 거절하거나 칸 값이 비면 빈 값이고 로그에 값과 주소가 없다")
    void snapshotFailsQuietly(CapturedOutput output) throws IOException {
        start(request -> new Answer(401, "application/json", "{\"error\":\"unauthorized\"}"));

        assertThat(probe.snapshot(manifest(), Map.of("api_key", SECRET), null)).isEmpty();
        assertThat(probe.snapshot(manifest(), Map.of(), null)).isEmpty();

        assertThat(output).contains("relay snapshot failed: status_401").contains("relay snapshot failed: missing_values")
            .doesNotContain(SECRET).doesNotContain("127.0.0.1");
    }


    @Test
    @DisplayName("원격 서버가 머리만 보내고 본문을 멈추면 기한이 지난 뒤 본문 읽기가 실패로 끝난다")
    void stalledBodyEndsAtTheDeadline() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        CountDownLatch release = new CountDownLatch(1);
        server.createContext("/mcp", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().flush();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.start();
        try {
            long started = System.nanoTime();
            assertThatThrownBy(() -> assertTimeoutPreemptively(Duration.ofSeconds(8), () -> {
                try (RemoteMcpReply reply = new RemoteMcpTransport().send("POST", remote().url(), Map.of(), new byte[0],
                    Duration.ofSeconds(1))) {
                    reply.body().readAllBytes();
                }
            })).isInstanceOf(IOException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(6));
        } finally {
            release.countDown();
        }
    }


    private record Answer(int status, String contentType, String body) {
    }


    private ConnectorManifest manifest() {
        return manifest(List.of(new ConnectorField("api_key", "REMOTE_API_KEY", "키", "", true, true, null, null)), remote());
    }


    private ConnectorManifest manifest(List<ConnectorField> fields, ConnectorRemote remote) {
        return new ConnectorManifest("remote-notes", "원격 메모", "", fields, "a", "remote", 2,
            List.of(new ConnectorTool("a", "READ", "none", null, null), new ConnectorTool("gone", "READ", "none", null, null)),
            List.of(), null, false, false, null, null, null, null, null, null, null, null, List.of(), List.of(), null, null, false,
            ConnectorTransport.REMOTE, remote);
    }


    private ConnectorRemote remote() {
        return new ConnectorRemote("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp",
            List.of(new ConnectorRemote.Header("Authorization", "Bearer ", "api_key")));
    }


    private void start(Function<JsonNode, Answer> answer) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", exchange -> handle(exchange, answer));
        server.start();
    }


    private void handle(HttpExchange exchange, Function<JsonNode, Answer> answer) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        seen.add(exchange.getRequestMethod() + " session=" + exchange.getRequestHeaders().getFirst("Mcp-Session-Id")
            + " version=" + exchange.getRequestHeaders().getFirst("MCP-Protocol-Version")
            + " auth=" + exchange.getRequestHeaders().getFirst("Authorization"));
        Answer reply = "DELETE".equals(exchange.getRequestMethod()) ? new Answer(200, null, "") : answer.apply(JSON.readTree(body));
        if (reply.contentType() != null) {
            exchange.getResponseHeaders().add("Content-Type", reply.contentType());
        }
        exchange.getResponseHeaders().add("Mcp-Session-Id", "s-1");
        byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(reply.status(), bytes.length == 0 ? -1 : bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
