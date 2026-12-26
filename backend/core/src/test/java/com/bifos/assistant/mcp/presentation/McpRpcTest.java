package com.bifos.assistant.mcp.presentation;

import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.shared.util.ToolFailureText;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.IntNode;
import static org.assertj.core.api.Assertions.assertThat;

/** 등록부로 부른 도구의 답이 비서가 받는 JSON 글자 그대로인지 본다. */
class McpRpcTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Test
    @DisplayName("성공한 도구의 답은 글 하나와 isError false 만 담는다")
    void writesSuccess() {
        assertThat(JSON.writeValueAsString(McpRpc.response(IntNode.valueOf(7), McpToolResult.text("첫 줄\n\"둘째\" 줄"))))
            .isEqualTo("{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"첫 줄\\n\\\"둘째\\\" 줄\"}],\"isError\":false}}");
    }


    @Test
    @DisplayName("실패한 도구의 답은 끝 줄이 있는 글과 isError true 를 담는다")
    void writesFailure() {
        McpToolResult failed = McpToolResult.failed(ToolFailureText.alternative("못 읽었다", "다시 부른다"));

        assertThat(JSON.writeValueAsString(McpRpc.response(IntNode.valueOf(7), failed))).isEqualTo(
            "{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"content\":[{\"type\":\"text\",\"text\":" + JSON.writeValueAsString(failed.text()) + "}],\"isError\":true}}");
    }
}
