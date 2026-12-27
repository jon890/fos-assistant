package com.bifos.assistant.mcp.tool.memory.application.dto;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolBody;
import tools.jackson.databind.JsonNode;

/** {@code memory_read} 의 인자다. 모르는 칸은 거절하지 않고 버린다. 사용자를 적어 보내도 읽는 사람은 origin 실행이 정한다. */
@ToolBody
public record MemoryReadArguments(JsonNode body) {

    /** @throws McpArgumentsRejected 번호가 없거나 정수가 아닐 때, 또는 지문이 불리언이 아닐 때 */
    public MemoryReadArguments {
        JsonNode id = body.get("id");
        if (id == null || !id.isIntegralNumber() || !id.canConvertToLong()) {
            throw new McpArgumentsRejected();
        }
        JsonNode fingerprint = body.get("fingerprint");
        if (fingerprint != null && !fingerprint.isNull() && !fingerprint.isBoolean()) {
            throw new McpArgumentsRejected();
        }
    }


    public long id() {
        return body.get("id").longValue();
    }


    /** 본문 지문 줄을 붙이는가. 없거나 null 이면 붙이지 않는다. */
    public boolean fingerprint() {
        JsonNode fingerprint = body.get("fingerprint");
        return fingerprint != null && fingerprint.isBoolean() && fingerprint.booleanValue();
    }


    /** 모델이 보낸 다른 칸을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "MemoryReadArguments[id=" + id() + "]";
    }
}
