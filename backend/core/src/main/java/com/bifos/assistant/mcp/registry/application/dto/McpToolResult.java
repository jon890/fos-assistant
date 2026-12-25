package com.bifos.assistant.mcp.registry.application.dto;

import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 도구 하나의 결과다. 결과 record 를 JSON 글로 바꾸는 일은 여기서만 한다. 칸 이름과 상태가 타입에 남도록 {@code Map} 은 받지 않는다.
 *
 * @param text 모델이 받는 글
 * @param error 하지 못했는가. 모델이 받는 {@code isError} 다
 */
public record McpToolResult(String text, boolean error) {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    public static McpToolResult json(Record body) {
        return new McpToolResult(JSON.writeValueAsString(body), false);
    }


    /** 상태 칸 없이 한 줄 글로 답하는 도구가 쓴다. */
    public static McpToolResult text(String text) {
        return new McpToolResult(text, false);
    }


    /** 항목의 목록이 결과 전체인 도구가 쓴다. */
    public static McpToolResult json(List<? extends Record> items) {
        return new McpToolResult(JSON.writeValueAsString(items), false);
    }


    /**
     * 바깥 글이 섞일 수 있는 결과다. {@code <external-data>} 로 감싼다.
     *
     * @param guide 감싼 글 뒤에 붙이는 안내
     */
    public static McpToolResult external(Record body, String guide) {
        return new McpToolResult(ExternalData.wrap(JSON.writeValueAsString(body)) + "\n" + guide, false);
    }


    /**
     * 바깥 글을 감싸고 그 앞에 안내를 둔다.
     *
     * @param lead 감싼 글 앞줄의 안내
     */
    public static McpToolResult externalAfter(String lead, Record body) {
        return new McpToolResult(lead + "\n" + ExternalData.wrap(JSON.writeValueAsString(body)), false);
    }


    /** 안내 없이 감싸기만 한다. */
    public static McpToolResult external(Record body) {
        return new McpToolResult(ExternalData.wrap(JSON.writeValueAsString(body)), false);
    }


    /** 항목의 목록이 결과 전체이고 바깥 글이 섞일 수 있다. */
    public static McpToolResult external(List<? extends Record> items) {
        return new McpToolResult(ExternalData.wrap(JSON.writeValueAsString(items)), false);
    }


    /** 글로 된 실패다. 끝 줄이 있는 실패 글만 받는다. */
    public static McpToolResult failed(ToolFailureText failure) {
        return new McpToolResult(failure.text(), true);
    }


    /** 까닭의 칸에 다음 방법을 {@code next} 칸으로 더한 실패다(docs/features/agent/tool-fallback/spec.md 의 REQ3). */
    public static McpToolResult failed(Record body, ToolFailureText next) {
        return new McpToolResult(withNext(body, next), true);
    }


    /** 바깥 글이 섞일 수 있는 실패다. {@code <external-data>} 로 감싼다. */
    public static McpToolResult externalFailed(Record body, ToolFailureText next) {
        return new McpToolResult(ExternalData.wrap(withNext(body, next)), true);
    }


    /** 같은 결과의 글 앞에 한 줄을 붙인다. */
    public McpToolResult after(String line) {
        return new McpToolResult(line + "\n" + text, error);
    }


    private static String withNext(Record body, ToolFailureText next) {
        ObjectNode fields = JSON.valueToTree(body);
        fields.put("next", next.endLine());
        return JSON.writeValueAsString(fields);
    }
}
