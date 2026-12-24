package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 도구 정의가 바뀐 서버로 다시 떴을 때 옛 연결이 받는 답의 모양을 실제 HTTP 로 본다. Hermes 는 이 알림을 받아야 등록한 도구 정의를 바꾼다. */
@BackendIntegrationTest
class McpToolListChangedHttpTest {

    private static final String LIST = "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/list\"}";

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private String token;


    @BeforeEach
    void issueToken() {
        token = tokens.issue("mcp-list-changed-" + UUID.randomUUID(), "list-changed").rawToken();
    }


    @Test
    @DisplayName("지금 정의로 맺은 연결과 세션이 없는 요청은 전과 같은 JSON 답을 받는다")
    void currentSessionGetsPlainJson() throws Exception {
        var initialized = send("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\"}", null);
        String session = initialized.headers().firstValue("Mcp-Session-Id").orElseThrow();

        for (HttpResponse<String> listed : List.of(send(LIST, session), send(LIST, null))) {
            assertThat(listed.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
            assertThat(json.readTree(listed.body()).path("result").path("tools").size()).isPositive();
        }
    }


    @Test
    @DisplayName("옛 정의로 맺은 연결은 첫 답 앞에 목록 변경 알림을 받고, 다시 읽은 뒤에는 JSON 답을 받는다")
    void staleSessionIsToldToListAgain() throws Exception {
        String session = UUID.randomUUID() + ".0123456789abcdef0123456789abcdef";

        var first = send(LIST, session);

        assertThat(first.headers().firstValue("Content-Type").orElseThrow()).startsWith("text/event-stream");
        List<JsonNode> events = first.body().lines().filter(line -> line.startsWith("data: "))
            .map(line -> json.readTree(line.substring("data: ".length()))).toList();
        assertThat(events).hasSize(2);
        assertThat(events.getFirst().path("method").asString()).isEqualTo("notifications/tools/list_changed");
        assertThat(events.getFirst().has("id")).isFalse();
        assertThat(events.getLast().path("id").asInt()).isEqualTo(7);

        var refreshed = send(LIST, session);

        assertThat(refreshed.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
        assertThat(events.getLast().path("result")).as("한글 설명까지 같은 목록").isEqualTo(json.readTree(refreshed.body()).path("result"));
    }


    @Test
    @DisplayName("서버가 먼저 보내는 스트림(GET)과 세션 끝내기(DELETE)는 열지 않는다")
    void standaloneStreamStaysClosed() throws Exception {
        for (String method : List.of("GET", "DELETE")) {
            var answer = client.send(request().method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(answer.statusCode()).as(method).isEqualTo(405);
        }
    }


    private HttpResponse<String> send(String body, String session) throws Exception {
        HttpRequest.Builder request = request().POST(HttpRequest.BodyPublishers.ofString(body));
        if (session != null) {
            request.header("Mcp-Session-Id", session);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }


    private HttpRequest.Builder request() {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
            .header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream")
            .header("Authorization", "Bearer " + token);
    }
}
