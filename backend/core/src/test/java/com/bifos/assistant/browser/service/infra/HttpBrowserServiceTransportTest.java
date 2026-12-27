package com.bifos.assistant.browser.service.infra;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.domain.BrowserRemoteScreen;
import com.bifos.assistant.browser.service.FakeServiceEndpoint;
import com.bifos.assistant.browser.service.application.dto.ServiceRequest;
import com.bifos.assistant.browser.service.application.dto.ServiceResponse;
import com.bifos.assistant.browser.service.domain.ServiceKeys;
import com.bifos.assistant.browser.service.domain.ServiceSignature;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HttpBrowserServiceTransportTest {

    private static final byte[] NO_BODY = new byte[0];
    private static final String CALLER = "system";
    private static final String DEADLINE = "5000";
    private static final String NONCE = "transportNonce0000001";

    private final Clock clock = Clock.systemUTC();
    private final byte[] containerKey = ServiceKeys.containerKey(new byte[ServiceKeys.KEY_BYTES], "container-a");
    private final FakeServiceEndpoint service = new FakeServiceEndpoint(clock, containerKey);
    private final HttpBrowserServiceTransport transport = new HttpBrowserServiceTransport();
    private HttpServer server;


    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            Map<String, String> headers = new HashMap<>();
            exchange.getRequestHeaders().forEach((name, values) -> headers.put(name.toLowerCase(), values.getFirst()));
            ServiceResponse response = service.answer(
                exchange.getRequestMethod(), exchange.getRequestURI().getPath(), headers, exchange.getRequestBody().readAllBytes());
            if (response.signature() != null) {
                exchange.getResponseHeaders().add(ServiceSignature.SIGNATURE, response.signature());
            }
            exchange.sendResponseHeaders(response.status(), response.body().length);
            exchange.getResponseBody().write(response.body());
            exchange.close();
        });
        server.start();
    }


    @AfterEach
    void stop() {
        server.stop(0);
    }


    @Test
    @DisplayName("서명 머리를 그대로 보내고, 응답의 상태와 서명 머리, 본문을 그대로 돌려준다")
    void carriesHeadersAndReturnsStatusSignatureAndBody() {
        ServiceResponse response = transport.send(request("GET", "/v1/ready", containerKey, clock.millis())).orElseThrow();

        assertThat(response.status()).isEqualTo(200);
        assertThat(new String(response.body())).contains("\"chromium\":true");
        assertThat(response.signature())
            .isEqualTo(ServiceSignature.response(ServiceKeys.authKey(containerKey), NONCE, 200, response.body()));
    }


    @Test
    @DisplayName("본문 없는 POST 도 서명이 맞게 닿는다")
    void postWithoutBodyIsAccepted() {
        ServiceResponse response = transport.send(request("POST", "/v1/startup.trim", containerKey, clock.millis())).orElseThrow();

        assertThat(response.status()).isEqualTo(200);
        assertThat(service.served()).containsExactly("/v1/startup.trim");
    }


    @Test
    @DisplayName("다른 열쇠로 서명하면 서명 머리가 없는 401 이 온다")
    void differentKeyGetsUnsignedRejection() {
        byte[] otherKey = ServiceKeys.containerKey(new byte[ServiceKeys.KEY_BYTES], "container-b");

        ServiceResponse response = transport.send(request("GET", "/v1/ready", otherKey, clock.millis())).orElseThrow();

        assertThat(response.status()).isEqualTo(401);
        assertThat(response.signature()).isNull();
        assertThat(new String(response.body())).contains("bad_auth");
    }


    @Test
    @DisplayName("60초를 벗어난 시각으로 서명하면 서명한 stale_request 가 온다")
    void staleTimeGetsSignedRejection() {
        ServiceResponse response = transport.send(request("GET", "/v1/ready", containerKey, clock.millis() - 120_000)).orElseThrow();

        assertThat(response.status()).isEqualTo(401);
        assertThat(response.signature()).isNotNull();
        assertThat(new String(response.body())).contains("stale_request");
        assertThat(service.served()).isEmpty();
    }


    @Test
    @DisplayName("받는 쪽이 없으면 예외 없이 빈 값을 돌려준다")
    void connectionFailureIsEmpty() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = socket.getLocalPort();
        }
        Map<String, String> signedHeaders = request("GET", "/v1/screen.stream", containerKey, clock.millis()).headers();
        ServiceRequest request = new ServiceRequest(
            URI.create("http://127.0.0.1:" + closedPort + "/v1/ready"), "GET", signedHeaders, NO_BODY, Duration.ofSeconds(2));

        assertThat(transport.send(request)).isEqualTo(Optional.empty());
        ServiceRequest stream = new ServiceRequest(
            URI.create("ws://127.0.0.1:" + closedPort + "/v1/screen.stream"), "GET", request.headers(), NO_BODY, Duration.ofSeconds(2));
        assertThat(transport.connect(stream, containerKey, event -> {
        }, () -> {
        })).as("스트림은 원인의 종류만 알린다").isEqualTo(new BrowserRemoteScreen.Unreachable("ConnectException"));
    }


    @Test
    @DisplayName("응답 본문이 상한을 넘으면 다 읽지 않고 빈 값을 돌려주고, 상한까지는 그대로 돌려준다")
    void oversizedBodyIsEmpty() throws IOException {
        HttpServer large = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        large.createContext("/over", exchange -> respond(exchange, HttpBrowserServiceTransport.MAX_BODY_BYTES + 1));
        large.createContext("/at", exchange -> respond(exchange, HttpBrowserServiceTransport.MAX_BODY_BYTES));
        large.start();
        try {
            String base = "http://127.0.0.1:" + large.getAddress().getPort();
            ServiceRequest over = new ServiceRequest(URI.create(base + "/over"), "GET", Map.of(), NO_BODY, Duration.ofSeconds(5));
            ServiceRequest at = new ServiceRequest(URI.create(base + "/at"), "GET", Map.of(), NO_BODY, Duration.ofSeconds(5));

            assertThat(transport.send(over)).isEmpty();
            assertThat(transport.send(at).orElseThrow().body()).hasSize(HttpBrowserServiceTransport.MAX_BODY_BYTES);
        } finally {
            large.stop(0);
        }
    }


    @Test
    @DisplayName("응답 머리만 오고 본문이 멈추면 요청의 시간 안에 빈 값을 돌려준다")
    void stalledBodyIsEmptyWithinTimeout() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        HttpServer stalled = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        stalled.setExecutor(Executors.newCachedThreadPool());
        stalled.createContext("/stall", exchange -> {
            exchange.sendResponseHeaders(200, 10);
            exchange.getResponseBody().write(new byte[1]);
            exchange.getResponseBody().flush();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        stalled.start();
        try {
            ServiceRequest request = new ServiceRequest(
                URI.create("http://127.0.0.1:" + stalled.getAddress().getPort() + "/stall"), "GET", Map.of(), NO_BODY, Duration.ofMillis(500));
            long started = System.nanoTime();

            Optional<ServiceResponse> response = transport.send(request);

            assertThat(response).isEmpty();
            assertThat(Duration.ofNanos(System.nanoTime() - started)).as("본문을 기다린 시간").isLessThan(Duration.ofSeconds(3));
        } finally {
            release.countDown();
            stalled.stop(0);
        }
    }


    private static void respond(HttpExchange exchange, int size) throws IOException {
        exchange.sendResponseHeaders(200, size);
        exchange.getResponseBody().write(new byte[size]);
        exchange.close();
    }


    private ServiceRequest request(String method, String path, byte[] key, long time) {
        String timeText = Long.toString(time);
        String signature = ServiceSignature.request(ServiceKeys.authKey(key), method, path, CALLER, timeText, DEADLINE, NONCE, NO_BODY);
        URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
        return new ServiceRequest(uri, method, Map.of(
            ServiceSignature.TIME, timeText,
            ServiceSignature.NONCE, NONCE,
            ServiceSignature.CALLER, CALLER,
            ServiceSignature.DEADLINE, DEADLINE,
            ServiceSignature.SIGNATURE, signature), NO_BODY, Duration.ofSeconds(5));
    }
}
