package com.bifos.assistant.testsupport;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * MCP 인자 오류 답을 읽는다. Control Plane 은 인자 오류를 {@code isError} 도구 결과로 답하고 그 글은
 * {@code {"code":"invalid_params","reason":…,"message":…,"next":…}} JSON 이다(docs/features/platform/mcp/flow.md 의 「인자 오류」).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class McpInvalidParams {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    /** JSON-RPC 응답이 인자 오류 도구 결과인가. */
    public static boolean is(JsonNode response) {
        return payload(response) != null;
    }


    /** 모델이 받는 실패 글을 {@code message} 와 끝 줄({@code next})을 줄바꿈으로 이어 돌려준다. 인자 오류가 아니면 null 이다. */
    public static String text(JsonNode response) {
        JsonNode payload = payload(response);
        return payload == null ? null : payload.path("message").asString() + "\n" + payload.path("next").asString();
    }


    private static JsonNode payload(JsonNode response) {
        JsonNode result = response.path("result");
        if (!result.path("isError").asBoolean(false)) {
            return null;
        }
        String text = result.path("content").path(0).path("text").asString("");
        if (!text.startsWith("{")) {
            return null;
        }
        JsonNode payload = JSON.readTree(text);
        return "invalid_params".equals(payload.path("code").asString(null)) ? payload : null;
    }
}
