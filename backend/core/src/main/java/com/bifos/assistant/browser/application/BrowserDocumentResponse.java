package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.BrowserHtmlResponse;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.domain.CdpEvent;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;

/** 탭의 첫 문서 요청과 응답을 CDP 에서 멈추고 본문을 렌더러에 넘기기 전에 읽는다. */
final class BrowserDocumentResponse {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    static final int MAX_BODY_BYTES = 2_000_000;
    private static final int CHUNK_BYTES = 64 * 1024;
    private static final String FETCH_PAUSED = "Fetch.requestPaused";

    private final BlockingQueue<JsonNode> events = new ArrayBlockingQueue<>(8);
    private final long deadline = System.nanoTime() + TIMEOUT.toNanos();


    void onEvent(CdpEvent event) {
        if (FETCH_PAUSED.equals(event.method())) {
            events.offer(event.params());
        }
    }


    void onClose() {
        events.offer(MissingNode.getInstance());
    }


    BrowserHtmlResponse read(CdpConnection connection, URI page) {
        String frame = command(connection, "Page.getFrameTree", Map.of()).path("frameTree").path("frame").path("id").asString("");
        if (frame.isEmpty()) {
            return BrowserHtmlResponse.failed();
        }
        command(connection, "Network.setBypassServiceWorker", Map.of("bypass", true));
        command(connection, "Emulation.setScriptExecutionDisabled", Map.of("value", true));
        command(connection, "Fetch.enable", Map.of("patterns", List.of(
            Map.of("urlPattern", "*", "requestStage", "Request"), Map.of("urlPattern", "*", "requestStage", "Response"))));
        // 이동 명령은 응답을 계속 보낼 때까지 기다릴 수 있다. 먼저 중단 사건을 처리한다.
        connection.send("Page.navigate", Map.of("url", page.toString())).whenComplete((result, error) -> {
            if (error != null || result.has("errorText")) {
                onClose();
            }
        });
        JsonNode request = nextEvent();
        if (!isDocument(request, frame, page) || request.has("responseStatusCode") || request.has("responseErrorReason")) {
            return BrowserHtmlResponse.blocked();
        }
        String requestId = request.path("requestId").asString("");
        command(connection, "Fetch.continueRequest", Map.of("requestId", requestId));
        return response(connection, nextEvent(), frame, page, requestId);
    }


    private BrowserHtmlResponse response(CdpConnection connection, JsonNode response, String frame, URI page, String requestId) {
        if (!isDocument(response, frame, page) || !requestId.equals(response.path("requestId").asString(""))) {
            return BrowserHtmlResponse.blocked();
        }
        int status = response.path("responseStatusCode").asInt(0);
        if (status < 100 || status > 599) {
            return BrowserHtmlResponse.failed();
        }
        String url = response.path("request").path("url").asString();
        if (status >= 300 && status < 400) {
            return BrowserHtmlResponse.response(url, status, header(response, "location", 2048), null, null);
        }
        String type = header(response, "content-type", 256);
        if (status != 200 || !isHtml(type)) {
            return BrowserHtmlResponse.response(url, status, null, null, null);
        }
        return BrowserHtmlResponse.response(url, status, null, body(connection, requestId), type);
    }


    private byte[] body(CdpConnection connection, String requestId) {
        String stream = command(connection, "Fetch.takeResponseBodyAsStream", Map.of("requestId", requestId)).path("stream").asString("");
        if (stream.isEmpty()) {
            throw new IllegalStateException("document stream missing");
        }
        // 탭을 닫으면 응답과 스트림이 함께 해제된다.
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        while (true) {
            JsonNode chunk = command(connection, "IO.read", Map.of("handle", stream, "size", CHUNK_BYTES));
            String data = chunk.path("data").asString();
            byte[] decoded;
            try {
                decoded = chunk.path("base64Encoded").asBoolean(false) ? Base64.getDecoder().decode(data) : data.getBytes(StandardCharsets.UTF_8);
            } catch (IllegalArgumentException ex) {
                throw new IllegalStateException("document stream chunk has invalid encoding");
            }
            if (decoded.length > MAX_BODY_BYTES - bytes.size()) {
                throw new IllegalStateException("document body too large");
            }
            bytes.writeBytes(decoded);
            if (chunk.path("eof").asBoolean(false)) {
                return bytes.toByteArray();
            }
        }
    }


    private static boolean isDocument(JsonNode event, String frame, URI page) {
        JsonNode request = event.path("request");
        return frame.equals(event.path("frameId").asString("")) && "Document".equals(event.path("resourceType").asString(""))
            && !event.path("requestId").asString("").isEmpty() && "GET".equals(request.path("method").asString(""))
            && matches(page, request.path("url").asString(""));
    }


    private static boolean matches(URI expected, String url) {
        URI actual = URI.create(url);
        String expectedPath = expected.getRawPath().isEmpty() ? "/" : expected.getRawPath();
        return "https".equals(actual.getScheme()) && expected.getHost().equals(actual.getHost())
            && (actual.getPort() == -1 || actual.getPort() == 443) && actual.getRawUserInfo() == null && actual.getRawFragment() == null
            && expectedPath.equals(actual.getRawPath()) && Objects.equals(expected.getRawQuery(), actual.getRawQuery());
    }


    private static String header(JsonNode response, String name, int limit) {
        for (JsonNode header : response.path("responseHeaders")) {
            if (name.equalsIgnoreCase(header.path("name").asString(""))) {
                String value = header.path("value").asString("");
                return value.isBlank() || value.length() > limit ? null : value;
            }
        }
        return null;
    }


    private static boolean isHtml(String contentType) {
        if (contentType == null) {
            return false;
        }
        String mime = contentType.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
        return "text/html".equals(mime) || "application/xhtml+xml".equals(mime);
    }


    private JsonNode nextEvent() {
        try {
            JsonNode event = events.poll(remaining(), TimeUnit.NANOSECONDS);
            if (event != null && !event.isMissingNode()) {
                return event;
            }
            throw new IllegalStateException("document request did not finish");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("document read interrupted");
        }
    }


    private JsonNode command(CdpConnection connection, String name, Map<String, Object> args) {
        return connection.send(name, args).orTimeout(remaining(), TimeUnit.NANOSECONDS).join();
    }


    private long remaining() {
        long nanos = deadline - System.nanoTime();
        if (nanos <= 0) {
            throw new IllegalStateException("document read timed out");
        }
        return nanos;
    }
}
