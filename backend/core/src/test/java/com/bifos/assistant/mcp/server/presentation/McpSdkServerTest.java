package com.bifos.assistant.mcp.server.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bifos.assistant.mcp.application.TestToolCatalogs;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCRequest;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** SDK 를 지난 인자와 결과가 도구가 주고받던 값과 같은지 본다. */
class McpSdkServerTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final McpSdkServer server = TestToolCatalogs.server();


    @Test
    @DisplayName("도구가 받는 인자는 null 인 칸, 정수와 소수의 구분, 큰 수, 칸의 순서까지 보낸 그대로이고 부른 스레드에서 돈다")
    void argumentsArriveUnchanged() throws IOException {
        String arguments = "{\"z\":null,\"a\":1,\"b\":1.0,\"c\":9007199254740993,\"d\":123456789012345678901234567890,\"e\":[{\"y\":null,\"x\":true}],\"f\":\"\"}";
        List<JsonNode> seen = new ArrayList<>();
        List<Thread> threads = new ArrayList<>();

        server.answer(request("tools/call", "{\"name\":\"a_tool\",\"arguments\":" + arguments + "}"), List.of(Map.of("name", "a_tool", "inputSchema", Map.of("type", "object"))), asked -> {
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

        var answer = server.answer(request("tools/call", "{\"name\":\"a_tool\",\"arguments\":{}}"), List.of(Map.of("name", "a_tool", "inputSchema", Map.of("type", "object"))), asked -> result);

        assertThat(json.readTree(json.writeValueAsString(answer)).path("result")).isEqualTo(json.readTree(json.writeValueAsString(result)));
    }


    @Test
    @DisplayName("ping 에는 빈 결과로 답한다")
    void answersPing() throws IOException {
        var answer = server.answer(request("ping", "{}"), List.of(), asked -> Map.of());

        assertThat(json.readTree(json.writeValueAsString(answer))).isEqualTo(json.readTree("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}"));
    }


    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "initialize | null",
        "initialize | {\"protocolVersion\":{\"secret\":\"보낸비밀\"}}",
        "initialize | {\"protocolVersion\":\"2025-03-26\",\"capabilities\":\"보낸비밀\",\"clientInfo\":{\"name\":\"c\",\"version\":\"1\"}}",
        "tools/call | {\"name\":\"a_tool\",\"arguments\":{},\"_meta\":\"보낸비밀\"}",
        "tools/call | {\"name\":\"a_tool\",\"arguments\":{\"fail\":true}}"})
    @DisplayName("도구 밖에서 난 예외는 고정된 글과 -32603 으로 답하고, 답과 로그에 보낸 값이 없으며 답에 클래스 이름이 없다")
    void failureHidesDetail(String method, String params) throws IOException {
        Logger root = (Logger)LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        var logs = new ListAppender<ILoggingEvent>();
        logs.start();
        root.addAppender(logs);
        String answer;
        try {
            answer = json.writeValueAsString(server.answer(request(method, params), List.of(Map.of("name", "a_tool", "inputSchema", Map.of("type", "object"))), asked -> {
                throw new IllegalStateException("보낸비밀 " + asked.name());
            }));
        } finally {
            root.detachAppender(logs);
        }

        assertThat(json.readTree(answer)).isEqualTo(json.readTree("{\"jsonrpc\":\"2.0\",\"id\":1,\"error\":{\"code\":-32603,\"message\":\"Internal error\"}}"));
        assertThat(logs.list).filteredOn(line -> line.getLevel() == Level.WARN).singleElement()
            .satisfies(line -> assertThat(line.getFormattedMessage()).contains("Exception"));
        assertThat(logs.list).allSatisfy(line -> {
            assertThat(line.getFormattedMessage()).doesNotContain("보낸비밀");
            assertThat(line.getThrowableProxy()).isNull();
        });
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
