package com.bifos.assistant.connector.secret.infra;

import com.bifos.assistant.hermes.domain.ConnectorRemote;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.FilterInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Executors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Control Plane 이 원격 MCP 서버에 Streamable HTTP 로 요청 하나를 보낸다(docs/features/platform/user-secret-store/design.md 의 「PR3 원격 중계」).
 *
 * <p>중계와 마지막 목록 받기가 함께 쓴다. redirect 는 따라가지 않는다. 주소, 헤더 값, 본문은 로그와 예외 메시지에 쓰지 않는다.
 */
@Component
public class RemoteMcpTransport {
    public static final String SESSION_HEADER = "Mcp-Session-Id";
    public static final String PROTOCOL_HEADER = "MCP-Protocol-Version";
    public static final String ACCEPT = "application/json, text/event-stream";
    /** 응답 하나에서 메시지를 찾으려고 읽는 바이트 수의 상한이다. */
    public static final int MESSAGE_MAX_BYTES = 4 * 1024 * 1024;
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** 기한이 지난 답의 본문을 닫는 예약이다. 데몬 스레드 하나라 종료를 막지 않는다. */
    private static final ScheduledExecutorService DEADLINES = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "remote-mcp-deadline");
        thread.setDaemon(true);
        return thread;
    });

    private final HttpClient http = HttpClient.newBuilder()
        .connectTimeout(CONNECT_TIMEOUT).followRedirects(HttpClient.Redirect.NEVER).build();


    /**
     * 요청 하나를 보내고 답을 받는다. 기한은 답의 머리와 본문 읽기를 함께 묶는다. 기한이 지나면 본문을 닫아 읽던 쪽이 {@link IOException} 으로
     * 끝난다. 원격 서버가 머리만 보내고 본문을 멈춰도 요청이 남지 않게 하려는 것이다.
     *
     * @param headers 보낼 헤더. 값이 든 헤더가 섞일 수 있어 남기지 않는다
     * @param body {@code POST} 본문. 다른 방법이면 null
     * @param timeout 답의 머리와 본문을 다 받을 때까지의 기한. null 이면 제한하지 않는다(알림 스트림)
     */
    public RemoteMcpReply send(String method, String url, Map<String, String> headers, byte[] body, Duration timeout)
        throws IOException, InterruptedException {
        long deadline = timeout == null ? 0 : System.nanoTime() + timeout.toNanos();
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body));
        if (timeout != null) {
            request.timeout(timeout);
        }
        headers.forEach(request::header);
        HttpResponse<InputStream> response = http.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
        InputStream stream = timeout == null ? response.body() : bounded(response.body(), deadline);
        return new RemoteMcpReply(response.statusCode(), response.headers().firstValue("Content-Type").orElse(null),
            response.headers().firstValue(SESSION_HEADER).orElse(null), stream);
    }


    /** 기한이 지나면 본문을 닫는다. 먼저 닫으면 예약을 거둔다. */
    private static InputStream bounded(InputStream stream, long deadline) {
        long remaining = Math.max(1, deadline - System.nanoTime());
        ScheduledFuture<?> expiry = DEADLINES.schedule(() -> closeQuietly(stream), remaining, TimeUnit.NANOSECONDS);
        return new FilterInputStream(stream) {
            @Override
            public void close() throws IOException {
                expiry.cancel(false);
                super.close();
            }
        };
    }


    private static void closeQuietly(InputStream stream) {
        try {
            stream.close();
        } catch (IOException ex) {
            // 기한이 지나 버리는 답이다.
        }
    }


    /** 헤더 틀에 칸 값을 넣은 헤더다. 칸 값이 비었으면 빈 값이다. */
    public static Optional<Map<String, String>> credentialHeaders(ConnectorRemote remote, Map<String, String> values) {
        Map<String, String> headers = staticHeaders(remote);
        for (ConnectorRemote.Header header : remote.headers()) {
            if (header.value() != null) {
                continue;
            }
            String value = values.get(header.field());
            if (value == null || value.isBlank()) {
                return Optional.empty();
            }
            headers.put(header.name(), header.prefix() + value);
        }
        return Optional.of(headers);
    }


    /** 인증 없이 조회하는 요청에도 같은 도구 선택을 적용한다. */
    public static Map<String, String> staticHeaders(ConnectorRemote remote) {
        Map<String, String> headers = new LinkedHashMap<>();
        for (ConnectorRemote.Header header : remote.headers()) {
            if (header.value() != null) {
                headers.put(header.name(), header.value());
            }
        }
        return headers;
    }


    /** 헤더에 단추 연결의 access token 을 더한다. 토큰은 언제나 이 자리로 가고 선언이 헤더 이름을 정하지 않는다. */
    public static Map<String, String> withBearer(Map<String, String> headers, String accessToken) {
        Map<String, String> added = new LinkedHashMap<>(headers);
        added.put("Authorization", "Bearer " + accessToken);
        return added;
    }


    /**
     * 답에서 그 id 의 JSON-RPC 응답을 찾는다. JSON 과 SSE 를 모두 읽는다. 본문은 다 읽지 않을 수 있고 닫지 않는다.
     *
     * @throws RemoteMcpFailure 찾지 못했거나 너무 크거나 모양이 틀렸다
     */
    public static JsonNode message(RemoteMcpReply reply, String id) throws RemoteMcpFailure {
        try {
            if (reply.contentType() != null && reply.contentType().toLowerCase().startsWith("text/event-stream")) {
                return sseMessage(reply.body(), id);
            }
            byte[] read = reply.body().readNBytes(MESSAGE_MAX_BYTES + 1);
            if (read.length > MESSAGE_MAX_BYTES) {
                throw new RemoteMcpFailure("too_large");
            }
            JsonNode node = JSON.readTree(read);
            if (!matches(node, id)) {
                throw new RemoteMcpFailure("malformed");
            }
            return node;
        } catch (IOException | RuntimeException ex) {
            throw new RemoteMcpFailure("malformed");
        }
    }


    private static JsonNode sseMessage(InputStream body, String id) throws IOException, RemoteMcpFailure {
        BufferedReader reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8));
        StringBuilder data = new StringBuilder();
        long seen = 0;
        String line;
        while ((line = reader.readLine()) != null) {
            seen += line.length() + 1L;
            if (seen > MESSAGE_MAX_BYTES) {
                throw new RemoteMcpFailure("too_large");
            }
            if (line.startsWith("data:")) {
                data.append(line.substring(line.startsWith("data: ") ? 6 : 5)).append('\n');
                continue;
            }
            if (line.isEmpty() && !data.isEmpty()) {
                JsonNode node = JSON.readTree(data.toString());
                if (matches(node, id)) {
                    return node;
                }
                data.setLength(0);
            }
        }
        if (!data.isEmpty()) {
            JsonNode node = JSON.readTree(data.toString());
            if (matches(node, id)) {
                return node;
            }
        }
        throw new RemoteMcpFailure("malformed");
    }


    private static boolean matches(JsonNode node, String id) {
        return node != null && node.isObject() && node.has("id") && id.equals(node.get("id").asString())
            && (node.has("result") || node.has("error"));
    }
}
