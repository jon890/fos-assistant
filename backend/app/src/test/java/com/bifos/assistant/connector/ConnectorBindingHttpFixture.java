package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.when;

import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.BindValues;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.infra.HttpHermesConnectorClient;
import com.bifos.assistant.hermes.infra.SandboxAttachmentDirectory;
import com.bifos.assistant.testsupport.InternalResponseContract;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 실제 Python plugin과 Spring 사이 HTTP만 관측한다. 업무 응답과 guard는 원본 소비자가 만든다. */
final class ConnectorBindingHttpFixture implements AutoCloseable {
    static final JsonMapper JSON = JsonMapper.builder().build();
    final List<JsonNode> wires = new CopyOnWriteArrayList<>();
    final List<JsonNode> callbacks = new CopyOnWriteArrayList<>();
    final List<Integer> callbackCodes = new CopyOnWriteArrayList<>();
    final AtomicReference<Runnable> observeCommit = new AtomicReference<>();
    final AtomicReference<Throwable> callbackFailure = new AtomicReference<>();
    /** Python 대역으로 중계하다 난 첫 오류다. 서버가 핸들러 예외를 삼키므로 {@link #assertNoRelayFailure} 가 검사 끝에서 드러낸다. */
    private final AtomicReference<Throwable> relayFailure = new AtomicReference<>();
    final AtomicInteger supportFailure = new AtomicInteger();
    final AtomicInteger pluginFailure = new AtomicInteger();
    final AtomicInteger heldFailure = new AtomicInteger();
    final AtomicReference<String> supportDefect = new AtomicReference<>();
    final AtomicReference<CountDownLatch> entered = new AtomicReference<>();
    final AtomicReference<CountDownLatch> release = new AtomicReference<>();
    final HttpHermesConnectorClient actual;
    private final HttpServer bridge;
    private final ExecutorService threads = Executors.newCachedThreadPool();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final Process python;
    private final Path startupOutput;
    private final String pythonBase;
    private final String springBase;
    private final String token;


    ConnectorBindingHttpFixture(int springPort, String token) throws Exception {
        this.springBase = "http://127.0.0.1:" + springPort;
        this.token = token;
        bridge = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        bridge.setExecutor(threads);
        bridge.createContext("/internal/connector-executions/support", this::support);
        bridge.createContext("/api", this::plugin);
        startupOutput = Files.createTempFile("connector-guard-startup-", ".log");
        Process started = null;
        try {
            bridge.start();
            String base = "http://127.0.0.1:" + bridge.getAddress().getPort();
            started = new ProcessBuilder("python3", "../hermes/tests/fixtures/guard_plugin_http.py", base, token)
                .redirectOutput(startupOutput.toFile()).redirectError(ProcessBuilder.Redirect.INHERIT).start();
            pythonBase = "http://127.0.0.1:" + awaitPort(started, startupOutput);
            actual = new HttpHermesConnectorClient(new HermesProperties("unused", base, token, base, null, null,
                Duration.ofSeconds(2), Duration.ofSeconds(90)), new SandboxAttachmentDirectory(System.getProperty("java.io.tmpdir")));
            python = started;
        } catch (Exception | AssertionError failure) {
            if (started != null) {
                started.destroyForcibly();
            }
            try {
                closeBridge();
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }


    /** Python 이 소켓을 연 뒤 내보낸 한 줄을 확인한다. 시작이 실패하면 그 자리에서 끝낸다. */
    private static int awaitPort(Process process, Path output) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (System.nanoTime() < deadline) {
            String ready = Files.readString(output);
            int newline = ready.indexOf('\n');
            if (newline >= 0) {
                return JSON.readTree(ready.substring(0, newline)).get("port").intValue();
            }
            if (!process.isAlive()) {
                throw new AssertionError("Python 대역이 준비 전에 끝났다. 종료 코드 " + process.exitValue());
            }
            Thread.sleep(20);
        }
        throw new AssertionError("Python 대역이 30초 안에 대기 포트를 알리지 않았다");
    }


    /** 공용 mock의 호출을 시험 안에서 만든 실제 HTTP 클라이언트에 위임한다. */
    void delegate(HermesConnectorClient hermes) {
        when(hermes.readCatalog()).thenAnswer(invocation -> actual.readCatalog());
        when(hermes.bindConnector(anyString(), anyString(), anyString(), nullable(String.class), nullable(String.class), any(JsonNode.class)))
            .thenAnswer(invocation -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                return actual.bindConnector(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2),
                    invocation.getArgument(3), invocation.getArgument(4), invocation.getArgument(5));
            });
        // 값을 감싼 연결은 값 받기 주소를 함께 보낸다. 대시보드는 보관 파일로 설치하지 않는다.
        when(hermes.bindConnector(anyString(), anyString(), anyString(), nullable(String.class), nullable(String.class),
            nullable(JsonNode.class), anyBoolean(), any(BindValues.class)))
                .thenAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    return actual.bindConnector(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2),
                        invocation.getArgument(3), invocation.getArgument(4), invocation.getArgument(5), invocation.getArgument(6),
                        invocation.getArgument(7));
                });
        when(hermes.bindConnector(anyString(), anyString(), anyString(), nullable(String.class), nullable(String.class)))
            .thenAnswer(invocation -> actual.bindConnector(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2),
                invocation.getArgument(3), invocation.getArgument(4)));
        when(hermes.readConnector(anyString(), anyString())).thenAnswer(invocation -> actual.readConnector(
            invocation.getArgument(0), invocation.getArgument(1)));
        when(hermes.probe(anyString(), anyString())).thenAnswer(invocation -> actual.probe(invocation.getArgument(0), invocation.getArgument(1)));
        when(hermes.unbindConnector(anyString(), anyString(), anyString())).thenAnswer(invocation -> actual.unbindConnector(
            invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2)));
        when(hermes.call(anyString(), anyString(), any(), nullable(String.class))).thenAnswer(invocation -> actual.call(
            invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2), invocation.getArgument(3)));
        when(hermes.call(anyString(), anyString(), any(), nullable(String.class), nullable(String.class))).thenAnswer(invocation -> actual.call(
            invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2), invocation.getArgument(3),
            invocation.getArgument(4)));
    }


    private void support(HttpExchange exchange) throws IOException {
        try {
            assertThat(exchange.getRequestHeaders().getFirst("Authorization")).isEqualTo("Bearer " + token);
            JsonNode request = JSON.readTree(exchange.getRequestBody().readAllBytes());
            callbacks.add(request);
            Runnable observation = observeCommit.get();
            if (observation != null) {
                observation.run();
            }
            HttpResponse<String> response = send(springBase + exchange.getRequestURI(), "POST", request.toString());
            callbackCodes.add(response.statusCode());
            int failure = supportFailure.get();
            String defect = supportDefect.get();
            String body = response.body();
            if (response.statusCode() == 200 && defect != null) {
                ObjectNode changed = (ObjectNode)JSON.readTree(body);
                changed.put(defect, defect.equals("nonce") ? "00000000-0000-4000-8000-000000000000" : "b".repeat(64));
                body = changed.toString();
            }
            reply(exchange, failure == 0 ? response.statusCode() : failure, body);
        } catch (Exception | AssertionError error) {
            callbackFailure.set(error);
            reply(exchange, 500, "{}");
            throw new IOException(error);
        }
    }


    private void plugin(HttpExchange exchange) throws IOException {
        try {
            assertThat(exchange.getRequestHeaders().getFirst("Authorization")).isEqualTo("Bearer " + token);
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            boolean bind = exchange.getRequestMethod().equals("PUT") && exchange.getRequestURI().getPath().equals("/api/connectors");
            if (bind) {
                wires.add(JSON.readTree(body));
            }
            if (bind && pluginFailure.get() != 0) {
                reply(exchange, pluginFailure.get(), "{}");
                return;
            }
            HttpResponse<String> response = sendPython(pythonBase + exchange.getRequestURI(), exchange.getRequestMethod(), body);
            CountDownLatch signal = bind ? entered.getAndSet(null) : null;
            if (signal != null) {
                signal.countDown();
                assertThat(release.get().await(60, TimeUnit.SECONDS)).as("설치 응답 대기 상한").isTrue();
            }
            reply(exchange, signal != null && heldFailure.get() != 0 ? heldFailure.get() : response.statusCode(), response.body());
        } catch (Exception | AssertionError error) {
            relayFailure.compareAndSet(null, error);
            reply(exchange, 500, "{}");
            throw new IOException(error);
        }
    }


    /** 중계 중 난 오류가 있으면 원인 그대로 실패시키고 비운다. Spring 쪽의 500 에 원인이 묻히지 않게 한다. */
    void assertNoRelayFailure() {
        Throwable failure = relayFailure.getAndSet(null);
        if (failure != null) {
            throw new AssertionError("Python 대역 중계 실패: " + failure, failure);
        }
    }


    private HttpResponse<String> send(String url, String method, String body) throws Exception {
        var publisher = body.isEmpty() ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body);
        return InternalResponseContract.check(http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
            .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
            .method(method, publisher).build(), HttpResponse.BodyHandlers.ofString()));
    }


    /**
     * Python 대역에 보내고, 응답이 연결을 닫는다고 알렸는지 확인한다.
     *
     * <p>{@code http.server} 는 HTTP/1.0 으로 답하고 연결을 닫으면서도 {@code Connection: close} 를 적지 않는다. JDK HttpClient 는
     * 그 연결을 풀에 돌려 다음 요청을 이미 닫힌 소켓에 보내고 EOF 로 끝난다. 대역이 헤더를 빠뜨리면 드물게 터지는 대신 바로 실패시킨다.
     */
    private HttpResponse<String> sendPython(String url, String method, String body) throws Exception {
        var response = send(url, method, body);
        assertThat(response.headers().firstValue("Connection")).as("Python 대역 응답의 Connection 헤더: " + url).hasValue("close");
        return response;
    }


    /** 검사 하나가 Java 쪽에 남긴 관측과 주입한 결함을 처음 상태로 되돌린다. Python 쪽 되돌림은 {@link #resetPlugin} 이 한다. */
    void resetObservations() {
        if (release.get() != null) {
            release.get().countDown();
        }
        wires.clear();
        callbacks.clear();
        callbackCodes.clear();
        observeCommit.set(null);
        callbackFailure.set(null);
        supportFailure.set(0);
        pluginFailure.set(0);
        heldFailure.set(0);
        supportDefect.set(null);
        entered.set(null);
        release.set(null);
    }


    /**
     * Python 쪽에서 검사가 바꾼 profile, 보관 파일, 플러그인 원본과 관측값을 준비 직후로 되돌린다.
     *
     * <p>{@code /fixture/reset} 은 준비를 마친 임시 디렉터리를 통째로 떠 둔 것으로 되돌리고, 되돌린 파일이 처음과 같은지 답한다.
     * 같지 않으면 다음 검사가 앞 검사의 상태를 보게 되므로 여기서 실패시킨다.
     */
    void resetPlugin() throws Exception {
        var response = sendPython(pythonBase + "/fixture/reset", "POST", "{}");
        assertThat(response.statusCode()).as("Python fixture 되돌리기: " + response.body()).isEqualTo(200);
        assertThat(JSON.readTree(response.body()).path("restored").booleanValue()).as("되돌린 파일이 준비 직후와 같다").isTrue();
    }


    JsonNode inspect() throws Exception {
        return JSON.readTree(sendPython(pythonBase + "/fixture/inspect", "GET", "").body());
    }


    void change(String mode) throws Exception {
        assertThat(sendPython(pythonBase + "/fixture/change", "POST", JSON.createObjectNode().put("mode", mode).toString()).statusCode())
            .isEqualTo(200);
    }


    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }


    @Override
    public void close() throws Exception {
        if (release.get() != null) {
            release.get().countDown();
        }
        python.destroy();
        if (!python.waitFor(5, TimeUnit.SECONDS)) {
            python.destroyForcibly();
        }
        closeBridge();
    }


    private void closeBridge() throws IOException {
        bridge.stop(0);
        threads.shutdownNow();
        http.close();
        Files.deleteIfExists(startupOutput);
    }
}
