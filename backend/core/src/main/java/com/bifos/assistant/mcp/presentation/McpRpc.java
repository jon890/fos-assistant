package com.bifos.assistant.mcp.presentation;

import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import java.util.List;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

/** JSON-RPC 응답 본문을 만든다. MCP 도구 handler 들이 같은 모양으로 답하게 한 곳에 둔다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class McpRpc {
    static final ToolFailureText INVALID_ARGUMENTS = McpArgumentsRejected.MALFORMED;
    /** 인자 오류의 JSON-RPC 오류 번호다. handler 가 이 번호로 답하면 {@link #asToolResult} 가 도구 결과로 바꾼다. */
    static final int INVALID_PARAMS_CODE = -32602;
    /** 인자 오류 도구 결과의 {@code code} 칸이다. fos-ctx 실행 기록이 이 값을 오류 종류로 보낸다. */
    static final String INVALID_PARAMS = "invalid_params";
    /** 거절 사유를 따로 정하지 않은 인자 오류의 사유다. */
    static final String INVALID_ARGUMENTS_REASON = McpArgumentsRejected.MALFORMED_REASON;
    private static final String REASON = "reason";


    /** 모델이 받는 인자 오류다. 끝 줄이 있는 글만 받는다(docs/features/agent/tool-fallback/spec.md 의 REQ3). */
    static Map<String, Object> invalidParams(JsonNode id, ToolFailureText reason) {
        return invalidParams(id, reason, INVALID_ARGUMENTS_REASON);
    }


    /**
     * 사유를 붙인 인자 오류다. handler 사이에서는 JSON-RPC {@code -32602} 모양으로 오가고, Hermes 에 답하기 전에 {@link #asToolResult} 가
     * {@code isError} 도구 결과로 바꾼다.
     *
     * @param kind 서버 로그와 도구 결과의 {@code reason} 칸에 남는 영문 사유 코드. 인자 값을 넣지 않는다
     */
    static Map<String, Object> invalidParams(JsonNode id, ToolFailureText reason, String kind) {
        Map<String, Object> body = base(id);
        body.put("error", Map.of("code", INVALID_PARAMS_CODE, "message", "Invalid params", "data", reason.text(), REASON, kind));
        return body;
    }


    /** 인자 오류(-32602) 답이면 그 거절 사유 코드다. 아니면 비어 있다. */
    static Optional<String> invalidParamsReason(Map<String, Object> body) {
        if (!(body.get("error") instanceof Map<?, ?> error) || !Integer.valueOf(INVALID_PARAMS_CODE).equals(error.get("code"))) {
            return Optional.empty();
        }
        return Optional.of(error.get(REASON) instanceof String kind ? kind : INVALID_ARGUMENTS_REASON);
    }


    /**
     * 인자 오류(-32602) 답을 {@code isError} 도구 결과로 바꾼다. 그 밖의 답은 그대로 돌려준다.
     *
     * <p>Hermes 는 JSON-RPC {@code error.data} 를 버리고 {@code MCPError: Invalid params} 만 모델에 넘겨, 모델이 고칠 방법을 받지 못한다.
     * 도구 결과의 글은 {@code {"code":"invalid_params","reason":…,"message":…,"next":…}} JSON 이고, {@code next} 가 REQ3 의 끝 줄이다.
     *
     * @param extra 그 도구의 결과에 더할 칸. 저장 도구면 저장 여부와 상태이고 아니면 비어 있다
     */
    static Map<String, Object> asToolResult(Map<String, Object> body, Map<String, Object> extra) {
        Optional<String> kind = invalidParamsReason(body);
        if (kind.isEmpty()) {
            return body;
        }
        String text = String.valueOf(((Map<?, ?>)body.get("error")).get("data"));
        int last = text.lastIndexOf('\n');
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("code", INVALID_PARAMS);
        fields.put(REASON, kind.get());
        fields.put("message", last < 0 ? text : text.substring(0, last));
        fields.putAll(extra);
        String next = last < 0 ? "" : text.substring(last + 1);
        ToolFailureText ending = next.startsWith(ToolFailureText.NEXT_PREFIX)
            ? ToolFailureText.alternative("", next.substring(ToolFailureText.NEXT_PREFIX.length()))
            : ToolFailureText.askUser("");
        return response((JsonNode)body.get("id"), McpToolService.jsonFailure(fields, ending));
    }


    static Map<String, Object> response(JsonNode id, Map<String, Object> result) {
        Map<String, Object> body = base(id);
        body.put("result", result);
        return body;
    }


    /** 등록부로 부른 도구의 답이다. 도구 결과를 MCP 의 모양으로 바꾸는 일은 여기서만 한다. */
    static Map<String, Object> response(JsonNode id, McpToolResult result) {
        Map<String, Object> body = base(id);
        body.put("result", new ToolContent(List.of(new TextContent("text", result.text())), result.error()));
        return body;
    }


    /** MCP {@code tools/call} 의 결과 모양이다. */
    private record ToolContent(List<TextContent> content, @JsonProperty("isError") boolean error) {
    }

    private record TextContent(String type, String text) {
    }


    static Map<String, Object> error(JsonNode id, int code, ToolFailureText message) {
        Map<String, Object> body = base(id);
        body.put("error", Map.of("code", code, "message", message.text()));
        return body;
    }


    /** 본문을 읽지 못한 요청의 답이다. 도구 호출에 이르지 못해 모델에게 가지 않으므로 끝 줄을 붙이지 않는다. */
    static Map<String, Object> parseError() {
        Map<String, Object> body = base(null);
        body.put("error", Map.of("code", -32700, "message", "Parse error"));
        return body;
    }


    /** 키가 있고 그 값이 글이다. */
    static boolean text(JsonNode arguments, String name) {
        JsonNode value = arguments.get(name);
        return value != null && value.isTextual();
    }


    private static Map<String, Object> base(JsonNode id) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jsonrpc", "2.0");
        body.put("id", id);
        return body;
    }
}
