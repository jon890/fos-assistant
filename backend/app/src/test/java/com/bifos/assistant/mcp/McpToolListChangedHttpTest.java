package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.instruction.application.dto.InstructionConfirmation;
import com.bifos.assistant.instruction.application.InstructionDocuments;
import com.bifos.assistant.instruction.application.dto.InstructionVersion;
import com.bifos.assistant.instruction.domain.InstructionDeclaration;
import com.bifos.assistant.instruction.domain.ToolInstructions;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.shared.domain.type.McpToolName;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 도구 목록을 다시 읽으라고 알릴 때의 답 모양을 실제 HTTP 로 본다. Hermes 는 이 알림을 받아야 등록한 도구 정의를 바꾼다. */
@BackendIntegrationTest
class McpToolListChangedHttpTest {

    private static final String INITIALIZE = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-03-26\",\"capabilities\":{},\"clientInfo\":{\"name\":\"client\",\"version\":\"1\"}}}";
    private static final String LIST = "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/list\"}";

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    InstructionDocuments documents;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private String token;


    @BeforeEach
    void issueToken() {
        token = tokens.issue("mcp-list-changed-" + UUID.randomUUID(), "list-changed").rawToken();
    }


    @Test
    @DisplayName("연결하며 처음 읽는 목록과 세션이 없는 요청은 JSON 답을 받는다")
    void connectingListGetsPlainJson() throws Exception {
        var initialized = send(INITIALIZE, null);
        String session = initialized.headers().firstValue("Mcp-Session-Id").orElseThrow();

        for (HttpResponse<String> listed : List.of(send(LIST, session), send(LIST, null))) {
            assertThat(contentType(listed)).startsWith("application/json");
            assertThat(json.readTree(listed.body()).path("result").path("tools").size()).isPositive();
        }
    }


    @Test
    @DisplayName("서버가 다시 떠 모르는 연결은 첫 답 앞에 목록 변경 알림을 받고, 다시 읽은 뒤에는 JSON 답을 받는다")
    void unknownSessionIsToldToListAgain() throws Exception {
        String session = UUID.randomUUID().toString();

        var first = send(LIST, session);

        assertThat(contentType(first)).startsWith("text/event-stream");
        List<JsonNode> events = first.body().lines().filter(line -> line.startsWith("data: "))
            .map(line -> json.readTree(line.substring("data: ".length()))).toList();
        assertThat(events).hasSize(2);
        assertThat(events.getFirst().path("method").asString()).isEqualTo("notifications/tools/list_changed");
        assertThat(events.getFirst().has("id")).isFalse();
        assertThat(events.getLast().path("id").asInt()).isEqualTo(7);

        var refreshed = send(LIST, session);

        assertThat(contentType(refreshed)).startsWith("application/json");
        assertThat(events.getLast().path("result")).as("한글 설명까지 같은 목록").isEqualTo(json.readTree(refreshed.body()).path("result"));
    }


    @Test
    @DisplayName("새로 맺은 연결은 목록을 읽은 다음 요청에서 목록 변경 알림을 한 번 받는다")
    void newConnectionIsToldOnceAfterListing() throws Exception {
        String session = send(INITIALIZE, null).headers().firstValue("Mcp-Session-Id").orElseThrow();

        assertThat(contentType(send(LIST, session))).startsWith("application/json");
        assertThat(contentType(send("{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"ping\"}", session))).startsWith("text/event-stream");
        assertThat(contentType(send(LIST, session))).startsWith("application/json");
        assertThat(contentType(send(LIST, session))).startsWith("application/json");
    }


    @Test
    @DisplayName("관리자가 도구 설명을 저장하면 이미 목록을 읽은 연결이 다음 요청에서 알림을 받고, 다시 읽은 목록에 고친 글이 있다")
    void savedDescriptionReachesConnectedList() throws Exception {
        InstructionDeclaration declaration = ToolInstructions.of(McpToolName.CONVERSATION_SEARCH).orElseThrow();
        String session = UUID.randomUUID().toString();
        send(LIST, session);
        String before = description(send(LIST, session));
        InstructionVersion current = documents.history(declaration).versions().getFirst();

        documents.save(declaration, current.body() + "\n\n관리자가 더한 문장이다.", current.revision(), null, InstructionConfirmation.NONE);

        assertThat(contentType(send("{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"ping\"}", session))).startsWith("text/event-stream");
        assertThat(description(send(LIST, session))).isEqualTo(before + " 관리자가 더한 문장이다.");
        assertThat(contentType(send(LIST, session))).as("한 번 알린 뒤에는 다시 알리지 않는다").startsWith("application/json");
    }


    private String description(HttpResponse<String> listed) {
        assertThat(contentType(listed)).startsWith("application/json");
        return json.readTree(listed.body()).path("result").path("tools").valueStream()
            .filter(tool -> tool.path("name").asString().equals(McpToolName.CONVERSATION_SEARCH.wire())).findFirst().orElseThrow().path("description").asString();
    }


    @ParameterizedTest
    @ValueSource(strings = {"notifications/cancelled", "notifications/progress", "notifications/initialized"})
    @DisplayName("id 가 없는 JSON-RPC 알림은 본문 없이 202 로 받고, 목록 변경 알림을 소비하지 않아 다음 요청에서 알린다")
    void messageWithoutIdKeepsPendingNotice(String method) throws Exception {
        String session = UUID.randomUUID().toString();

        var notified = send("{\"jsonrpc\":\"2.0\",\"method\":\"" + method + "\",\"params\":{\"requestId\":3}}", session);

        assertThat(notified.statusCode()).isEqualTo(202);
        assertThat(notified.body()).isEmpty();
        assertThat(contentType(send(LIST, session))).startsWith("text/event-stream");
    }


    @Test
    @DisplayName("서버가 먼저 보내는 스트림(GET)과 세션 끝내기(DELETE)는 열지 않는다")
    void standaloneStreamStaysClosed() throws Exception {
        for (String method : List.of("GET", "DELETE")) {
            var answer = client.send(request().method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(answer.statusCode()).as(method).isEqualTo(405);
        }
    }


    private static String contentType(HttpResponse<String> answer) {
        return answer.headers().firstValue("Content-Type").orElseThrow();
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
