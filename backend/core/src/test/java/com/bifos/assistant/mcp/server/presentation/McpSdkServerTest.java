package com.bifos.assistant.mcp.server.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.mcp.application.TestToolCatalogs;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCRequest;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** SDK 를 지난 인자와 결과가 도구가 주고받던 값과 같은지 본다. */
class McpSdkServerTest {
    private static final List<Map<String, Object>> TOOL = List.of(Map.of("name", "a_tool", "inputSchema", Map.of("type", "object")));
    private final JsonMapper json = JsonMapper.builder().build();
    private final McpSdkServer server = TestToolCatalogs.server();


    @Test
    @DisplayName("도구가 받는 인자는 null 인 칸, 정수와 소수의 구분, 큰 수, 칸의 순서까지 보낸 그대로이고 부른 스레드에서 돈다")
    void argumentsArriveUnchanged() throws IOException {
        String arguments = "{\"z\":null,\"a\":1,\"b\":1.0,\"c\":9007199254740993,\"d\":123456789012345678901234567890,\"e\":[{\"y\":null,\"x\":true}],\"f\":\"\"}";
        List<JsonNode> seen = new ArrayList<>();
        List<Thread> threads = new ArrayList<>();

        server.answer(request("tools/call", "{\"name\":\"a_tool\",\"arguments\":" + arguments + "}"), TOOL, asked -> {
            seen.add(json.valueToTree(asked.arguments()));
            threads.add(Thread.currentThread());
            return Map.of("content", List.of(), "isError", false);
        });

        assertThat(json.writeValueAsString(seen.getFirst())).isEqualTo(json.writeValueAsString(json.readTree(arguments)));
        assertThat(seen.getFirst().path("a").isIntegralNumber()).isTrue();
        assertThat(seen.getFirst().path("b").isIntegralNumber()).isFalse();
        assertThat(threads).containsExactly(Thread.currentThread());
    }


    @Test
    @DisplayName("글과 그림이 함께 든 결과를 같은 모양으로 답한다")
    void keepsImageContent() throws IOException {
        Map<String, Object> result = Map.of("content", List.of(Map.of("type", "text", "text", "글"), Map.of("type", "image", "mimeType", "image/jpeg", "data", "AAAA")),
            "isError", false);

        var answer = server.answer(request("tools/call", "{\"name\":\"a_tool\",\"arguments\":{}}"), TOOL, asked -> result);

        assertThat(json.readTree(json.writeValueAsString(answer)).path("result")).isEqualTo(json.readTree(json.writeValueAsString(result)));
    }


    @Test
    @DisplayName("ping 에는 빈 결과로 답한다")
    void answersPing() throws IOException {
        var answer = server.answer(request("ping", "{}"), List.of(), asked -> Map.of());

        assertThat(json.readTree(json.writeValueAsString(answer))).isEqualTo(json.readTree("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}"));
    }


    @ParameterizedTest
    @ValueSource(strings = {"", "글", "[]", "[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}]"})
    @DisplayName("JSON 객체가 아닌 본문은 읽지 못한 것이다")
    void unreadableBody(String body) {
        assertThatThrownBy(() -> server.read(body)).isInstanceOf(IOException.class);
    }


    @ParameterizedTest
    @ValueSource(strings = {"null", "{}", "{\"id\":1,\"method\":\"ping\"}", "{\"jsonrpc\":\"2.0\",\"id\":null,\"method\":\"ping\"}"})
    @DisplayName("JSON 이지만 JSON-RPC 메시지가 아닌 본문은 RuntimeException 이다")
    void notJsonRpc(String body) {
        assertThatThrownBy(() -> server.read(body)).isInstanceOf(RuntimeException.class);
    }


    private JSONRPCRequest request(String method, String params) throws IOException {
        return (JSONRPCRequest)server.read("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":" + params + "}");
    }
}
