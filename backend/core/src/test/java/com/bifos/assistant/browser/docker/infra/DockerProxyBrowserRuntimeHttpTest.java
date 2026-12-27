package com.bifos.assistant.browser.docker.infra;

import com.bifos.assistant.browser.config.BrowserProperties;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.HostedBrowser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.FakeBrowserService;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.client.BufferingClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(OutputCaptureExtension.class)
class DockerProxyBrowserRuntimeHttpTest {

    private static final String KEY = "0123456789abcdef".repeat(4);
    private static final BrowserRef CREATED = new BrowserRef("created");
    private static final JsonMapper MAPPER = JsonMapper.builder().build();


    @Test
    @DisplayName("운영 HTTP 생성자는 Docker proxy 에 고정 길이 요청을 보내고 응답을 읽는다")
    void sendsFixedLengthRequestsToProxy() throws Exception {
        try (ProxyServer proxy = new ProxyServer(6)) {
            DockerServiceRoutes routes = routes();
            DockerProxyBrowserRuntime runtime = new DockerProxyBrowserRuntime(
                LiveProperties.fixed(BrowserProperties.class, properties("http://127.0.0.1:" + proxy.port())), routes);

            assertThat(runtime.create(KEY)).isEqualTo(CREATED);
            runtime.start(CREATED);
            runtime.stop(CREATED);
            runtime.remove(CREATED);
            assertThat(runtime.locate(CREATED)).isTrue();
            assertThat(routes.route(CREATED).map(route -> route.http().toString())).contains("http://192.0.2.10:10001");
            assertThat(runtime.list()).containsExactly(new HostedBrowser(new BrowserRef("listed"), KEY, true));

            List<Request> requests = proxy.requests();
            assertThat(requests)
                .extracting(Request::requestLine)
                .containsExactly(
                    "POST /containers/create HTTP/1.1",
                    "POST /containers/created/start HTTP/1.1",
                    "POST /containers/created/stop?t=10 HTTP/1.1",
                    "DELETE /containers/created?force=1 HTTP/1.1",
                    "GET /containers/created/json HTTP/1.1",
                    "GET /containers/json?all=1&filters=%7B%22label%22%3A%5B%22fos-browser%3D1%22%5D%7D HTTP/1.1");
            assertThat(requests.subList(0, 4)).allSatisfy(request -> {
                assertThat(request.header("transfer-encoding")).isNull();
                assertThat(request.header("content-length")).isNotNull();
            });
            assertThat(requests.get(0).body().length)
                .isEqualTo(Integer.parseInt(requests.get(0).header("content-length")));
            JsonNode body = MAPPER.readTree(requests.get(0).body());
            assertThat(body.path("Image").asString()).isEqualTo("example/browser:test");
            assertThat(body.path("Labels").path("fos-browser-user").asString()).isEqualTo(KEY);
            assertThat(body.path("HostConfig").path("Binds").get(0).asString())
                .isEqualTo("/example/브라우저-profiles/" + KEY + ":/example/profile:rw");
            assertThat(requests.subList(1, 4))
                .allSatisfy(request -> assertThat(request.header("content-length")).isEqualTo("0"));
            assertThat(requests.subList(4, 6)).allSatisfy(request -> {
                assertThat(request.header("transfer-encoding")).isNull();
                assertThat(request.header("content-length")).isNull();
            });
        }
    }


    private static Stream<Arguments> calls() {
        return Stream.of(call("create", runtime -> runtime.create(KEY)), call("start", runtime -> runtime.start(CREATED)),
            call("stop", runtime -> runtime.stop(CREATED)), call("remove", runtime -> runtime.remove(CREATED)),
            call("inspect", runtime -> runtime.locate(CREATED)), call("inspect", runtime -> runtime.image(CREATED)),
            call("inspect", runtime -> runtime.exitCode(CREATED)), call("list", DockerProxyBrowserRuntime::list));
    }


    private static Arguments call(String action, Consumer<DockerProxyBrowserRuntime> request) {
        return Arguments.of(action, request);
    }


    @ParameterizedTest(name = "{0}")
    @MethodSource("calls")
    @DisplayName("proxy 가 연결을 거절하면 조회와 변경 모두 잠시 쓸 수 없다는 오류이고, 로그 한 줄에 주소와 넘긴 값을 남기지 않는다")
    void reportsUnavailableWhenProxyRefusesConnection(String action, Consumer<DockerProxyBrowserRuntime> request, CapturedOutput output) throws Exception {
        int closed;
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closed = server.getLocalPort();
        }
        DockerProxyBrowserRuntime runtime = new DockerProxyBrowserRuntime(
            LiveProperties.fixed(BrowserProperties.class, properties("http://127.0.0.1:" + closed)), routes());

        assertThatThrownBy(() -> request.accept(runtime)).isInstanceOfSatisfying(ApiException.class, ex -> {
            assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_UNAVAILABLE);
            assertThat(ex).hasMessageContaining("temporarily unavailable").hasMessageNotContaining("127.0.0.1").hasNoCause();
        });
        assertThat(output.getAll().lines().filter(line -> line.contains("browser proxy"))).singleElement().asString()
            .contains("unreachable action=" + action + " kind=ConnectException").doesNotContain("127.0.0.1", String.valueOf(closed), KEY, "created");
    }


    @ParameterizedTest(name = "{0}")
    @MethodSource("calls")
    @DisplayName("proxy 가 요청을 받고 답하지 않으면 처리됐을 수 있다고 알리고 요청을 다시 보내지 않는다")
    void neverRepeatsRequestWithoutAnswer(String action, Consumer<DockerProxyBrowserRuntime> request, CapturedOutput output) throws Exception {
        try (SilentProxy proxy = new SilentProxy(false)) {
            assertUncertain(proxy, action, request, output);
        }
    }


    @ParameterizedTest(name = "{0}")
    @MethodSource("calls")
    @DisplayName("proxy 가 요청을 받은 뒤 답 없이 끊으면 처리됐을 수 있다고 알리고 변경 요청을 다시 보내지 않는다")
    void neverRepeatsChangeAfterDroppedConnection(String action, Consumer<DockerProxyBrowserRuntime> request, CapturedOutput output) throws Exception {
        try (SilentProxy proxy = new SilentProxy(true)) {
            assertUncertain(proxy, action, request, output);
        }
    }


    private static void assertUncertain(SilentProxy proxy, String action, Consumer<DockerProxyBrowserRuntime> request, CapturedOutput output) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofMillis(300));
        DockerProxyBrowserRuntime runtime = new DockerProxyBrowserRuntime(
            LiveProperties.fixed(BrowserProperties.class, properties("http://127.0.0.1:" + proxy.port())),
            routes(), RestClient.builder().requestFactory(new BufferingClientHttpRequestFactory(factory)));

        assertThatThrownBy(() -> request.accept(runtime)).isInstanceOfSatisfying(ApiException.class, ex -> {
            assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_UNAVAILABLE);
            assertThat(ex).hasMessageContaining("may have been carried out").hasNoCause();
        });
        assertThat(output.getAll()).contains("browser proxy did not answer action=" + action);
        // 조회는 끊기면 JDK 가 한 번 더 보낸다. 변경은 처리됐을 수 있어 한 번만 간다
        if (!List.of("inspect", "list").contains(action)) {
            assertThat(proxy.received()).isEqualTo(1);
        }
    }


    private static DockerServiceRoutes routes() {
        return new DockerServiceRoutes(FakeBrowserService.ready());
    }


    private static BrowserProperties properties(String proxyUrl) {
        return new BrowserProperties(
            true,
            proxyUrl,
            "example/browser:test",
            "example-browser",
            9999,
            "build/unused",
            "/example/브라우저-profiles/",
            "/example/profile",
            1024,
            1.5,
            256,
            128,
            2,
            Duration.ofMinutes(10),
            Duration.ofSeconds(30),
            Duration.ofMinutes(30),
            Duration.ofMinutes(30),
            null, Duration.ofSeconds(10), 4, null);
    }


    private record Request(String requestLine, Map<String, String> headers, byte[] body) {

        String header(String name) {
            return headers.get(name);
        }
    }

    /** 요청을 읽기만 하고 답하지 않는 proxy 다. {@code drop} 이면 읽은 뒤 연결을 끊는다. */
    private static final class SilentProxy implements AutoCloseable {

        private final ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        private final List<Socket> sockets = new CopyOnWriteArrayList<>();
        private final AtomicInteger received = new AtomicInteger();


        SilentProxy(boolean drop) throws IOException {
            CompletableFuture.runAsync(() -> {
                while (!server.isClosed()) {
                    try {
                        Socket socket = server.accept();
                        sockets.add(socket);
                        ProxyServer.readRequest(socket);
                        received.incrementAndGet();
                        if (drop) {
                            socket.close();
                        }
                    } catch (IOException ex) {
                        // 테스트가 끝나 닫혔거나 상대가 끊었다. 닫혔으면 반복이 끝난다
                    }
                }
            });
        }


        int port() {
            return server.getLocalPort();
        }


        int received() {
            return received.get();
        }


        @Override
        public void close() throws IOException {
            server.close();
            for (Socket socket : sockets) {
                socket.close();
            }
        }
    }

    private static final class ProxyServer implements AutoCloseable {

        private final ServerSocket server;
        private final CompletableFuture<List<Request>> received;


        ProxyServer(int requestCount) throws IOException {
            server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
            received = CompletableFuture.supplyAsync(() -> serve(requestCount));
        }


        int port() {
            return server.getLocalPort();
        }


        List<Request> requests() throws Exception {
            return received.get(5, TimeUnit.SECONDS);
        }


        @Override
        public void close() throws IOException {
            server.close();
        }


        private List<Request> serve(int requestCount) {
            try {
                List<Request> requests = new ArrayList<>();
                for (int index = 0; index < requestCount; index++) {
                    try (Socket socket = server.accept()) {
                        socket.setSoTimeout(5_000);
                        Request request = readRequest(socket);
                        requests.add(request);
                        writeResponse(socket, request, index);
                    }
                }
                return requests;
            } catch (IOException ex) {
                throw new IllegalStateException(ex);
            }
        }


        private static Request readRequest(Socket socket) throws IOException {
            BufferedInputStream input = new BufferedInputStream(socket.getInputStream());
            String requestLine = readLine(input);
            Map<String, String> headers = new LinkedHashMap<>();
            for (String line = readLine(input); !line.isEmpty(); line = readLine(input)) {
                int colon = line.indexOf(':');
                headers.put(
                    line.substring(0, colon).toLowerCase(),
                    line.substring(colon + 1).trim());
            }
            int length = Integer.parseInt(headers.getOrDefault("content-length", "0"));
            return new Request(requestLine, headers, input.readNBytes(length));
        }


        private static String readLine(BufferedInputStream input) throws IOException {
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            for (int value = input.read(); value != '\n'; value = input.read()) {
                if (value == -1) {
                    throw new IOException("unexpected end of HTTP request");
                }
                if (value != '\r') {
                    line.write(value);
                }
            }
            return line.toString(StandardCharsets.US_ASCII);
        }


        private static void writeResponse(Socket socket, Request request, int index) throws IOException {
            boolean needsLength = request.requestLine().startsWith("POST")
                || request.requestLine().startsWith("DELETE");
            boolean rejected = request.header("transfer-encoding") != null
                || (needsLength && request.header("content-length") == null);
            String body = switch (index) {
                case 0 -> "{\"Id\":\"created\"}";
                case 4 -> "{\"NetworkSettings\":{\"Networks\":{\"example-browser\":{\"IPAddress\":\"192.0.2.10\"}}}}";
                case 5 ->
                    "[{\"Id\":\"listed\",\"State\":\"running\",\"Labels\":{\"fos-browser-user\":\"" + KEY + "\"}}]";
                default -> "";
            };
            int status = rejected ? 403 : (index == 0 ? 201 : (index >= 4 ? 200 : 204));
            OutputStream output = socket.getOutputStream();
            output.write(("HTTP/1.1 " + status + (rejected ? " Forbidden" : " OK") + "\r\nContent-Length: "
                + body.getBytes(StandardCharsets.UTF_8).length
                + "\r\nContent-Type: application/json\r\nConnection: close\r\n\r\n"
                + body)
                    .getBytes(StandardCharsets.UTF_8));
            output.flush();
        }
    }
}
