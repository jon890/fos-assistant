package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.info.BuildProperties;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Hermes 가 기대는 {@code /mcp} 응답의 모양을 실제 HTTP 로 고정한다. 도구마다의 결과는 그 도구의 테스트가 본다. */
@BackendIntegrationTest
class McpProtocolHttpTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    McpToolService tools;

    @Autowired
    BuildProperties build;

    private final JsonMapper json = JsonMapper.builder().build();
    private String token;


    @BeforeEach
    void issueToken() {
        token = tokens.issue("mcp-protocol-" + UUID.randomUUID(), "protocol").rawToken();
    }


    @Test
    @DisplayName("더 새 프로토콜을 요청해도 initialize 는 정해 둔 버전과 도구 기능, 서버 정보만 답하고 세션 번호를 준다")
    void initializeAnswersPinnedVersion() throws Exception {
        var answer = post("{\"jsonrpc\":\"2.0\",\"id\":0,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-11-25\",\"capabilities\":{\"sampling\":{}},"
            + "\"clientInfo\":{\"name\":\"client\",\"version\":\"1\"}}}");

        assertThat(json.readTree(answer.body())).isEqualTo(json.readTree("{\"jsonrpc\":\"2.0\",\"id\":0,\"result\":{\"protocolVersion\":\"2025-03-26\","
            + "\"capabilities\":{\"tools\":{\"listChanged\":true}},\"serverInfo\":{\"name\":\"fos-assistant\",\"version\":\"" + build.getVersion() + "\"}}}"));
        assertThat(answer.headers().firstValue("Mcp-Session-Id")).hasValueSatisfying(id -> assertThat(UUID.fromString(id)).isNotNull());
    }


    @Test
    @DisplayName("tools/list 는 도구 정의를 이름, 설명, 인자 스키마까지 카탈로그와 같게 같은 순서로 준다")
    void listsDefinitionsUnchanged() throws Exception {
        JsonNode answer = json.readTree(post("{\"jsonrpc\":\"2.0\",\"id\":\"list-1\",\"method\":\"tools/list\",\"params\":{}}").body());

        var expected = json.createObjectNode().put("jsonrpc", "2.0").put("id", "list-1");
        expected.putObject("result").set("tools", json.readTree(json.writeValueAsString(tools.tools())));
        assertThat(answer).isEqualTo(expected);
    }


    @ParameterizedTest
    @ValueSource(strings = {"no_such_tool", "이름이 아닌 글", "browser_tabs"})
    @DisplayName("없는 도구는 -32601 과 다음 방법이 든 글로 답한다")
    void unknownToolKeepsGuide(String name) throws Exception {
        JsonNode answer = json.readTree(post("{\"jsonrpc\":\"2.0\",\"id\":\"call-1\",\"method\":\"tools/call\",\"params\":{\"name\":\"" + name + "\",\"arguments\":{}}}").body());

        assertThat(answer).isEqualTo(json.readTree("{\"jsonrpc\":\"2.0\",\"id\":\"call-1\",\"error\":{\"code\":-32601,"
            + "\"message\":\"Method not found\\n다음 방법: tools/list 에 있는 도구 이름으로 다시 부른다\"}}"));
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\"}",
        "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":{\"arguments\":{}}}",
        "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":{\"name\":3,\"arguments\":{}}}",
        "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":{\"name\":\"memory_read\"}}",
        "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":{\"name\":\"memory_read\",\"arguments\":\"글\"}}"})
    @DisplayName("이름이나 인자의 모양이 틀린 호출은 JSON-RPC 오류가 아니라 고칠 방법이 든 도구 결과로 답한다")
    void malformedCallIsToolResult(String request) throws Exception {
        JsonNode answer = json.readTree(post(request).body());

        assertThat(answer.propertyNames()).containsExactlyInAnyOrder("jsonrpc", "id", "result");
        assertThat(answer.path("id").asInt()).isEqualTo(5);
        assertThat(answer.path("result").propertyNames()).containsExactlyInAnyOrder("content", "isError");
        assertThat(answer.at("/result/isError").asBoolean()).isTrue();
        assertThat(json.readTree(answer.at("/result/content/0/text").asString())).isEqualTo(json.readTree("{\"code\":\"invalid_params\","
            + "\"reason\":\"invalid_arguments\",\"message\":\"인자 형식이 올바르지 않습니다.\",\"next\":\"다음 방법: 도구 설명의 인자 형식에 맞게 고쳐 다시 부른다\"}"));
    }


    @Test
    @DisplayName("서명이 없는 호출은 도구를 돌리지 않고 맥락을 확인할 수 없다는 도구 결과로 답한다")
    void unsignedCallIsRefused() throws Exception {
        JsonNode answer = json.readTree(post("{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"tools/call\",\"params\":{\"name\":\"memory_read\",\"arguments\":{\"id\":1}}}").body());

        var expected = json.createObjectNode().put("jsonrpc", "2.0").put("id", 6);
        expected.set("result", json.readTree(json.writeValueAsString(tools.invalidContext())));
        assertThat(answer).isEqualTo(expected);
    }


    @Test
    @DisplayName("모르는 메서드는 -32601, 읽지 못한 본문은 번호가 null 인 -32700 이고 둘 다 HTTP 200 이다")
    void protocolErrorsKeepCodes() throws Exception {
        var unknown = post("{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"server/discover\",\"params\":{}}");
        var broken = post("{\"jsonrpc\":");

        assertThat(unknown.statusCode()).isEqualTo(200);
        assertThat(json.readTree(unknown.body()).path("id").asInt()).isEqualTo(7);
        assertThat(json.readTree(unknown.body()).at("/error/code").asInt()).isEqualTo(-32601);
        assertThat(broken.statusCode()).isEqualTo(200);
        assertThat(json.readTree(broken.body())).isEqualTo(json.readTree("{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32700,\"message\":\"Parse error\"}}"));
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"initialize\"}",
        "{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-03-26\",\"capabilities\":\"보낸값\"}}",
        "{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"tools/call\",\"params\":{\"name\":\"memory_read\",\"arguments\":{\"id\":1},\"_meta\":\"보낸값\"}}"})
    @DisplayName("SDK 가 읽지 못한 칸은 클래스 이름과 보낸 값 없이 고정된 -32603 으로 답한다")
    void unreadableFieldHidesDetail(String request) throws Exception {
        var answer = post(request);

        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(json.readTree(answer.body())).isEqualTo(json.readTree("{\"jsonrpc\":\"2.0\",\"id\":8,\"error\":{\"code\":-32603,\"message\":\"Internal error\"}}"));
    }


    private HttpResponse<String> post(String body) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
            .header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream").header("Authorization", "Bearer " + token)
            .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }
}
