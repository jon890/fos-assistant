package com.bifos.assistant.mcp.tool.memory.application.dto;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolBody;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * {@code memory_read} 의 인자다. 번호는 하나면 {@code id}, 여럿이면 {@code ids} 로 받는다. 모르는 칸은 거절하지 않고 버린다. 사용자를 적어 보내도 읽는 사람은
 * origin 실행이 정한다.
 */
@ToolBody
public record MemoryReadArguments(JsonNode body) {

    /** 한 번에 받는 번호의 수다. 짧은 기억(본문 2,000자까지) 스무 개가 결과 하나의 글자 수 상한에 들어간다. */
    public static final int MAX_IDS = 20;


    /** @throws McpArgumentsRejected 번호가 없거나 정수가 아니거나 {@link #MAX_IDS} 를 넘을 때, 또는 지문이 불리언이 아닐 때 */
    public MemoryReadArguments {
        Set<Long> ids = idsOf(body);
        if (ids.isEmpty() || ids.size() > MAX_IDS) {
            throw new McpArgumentsRejected();
        }
        JsonNode fingerprint = body.get("fingerprint");
        if (fingerprint != null && !fingerprint.isNull() && !fingerprint.isBoolean()) {
            throw new McpArgumentsRejected();
        }
    }


    /** 읽을 번호다. 준 차례대로이고 겹친 번호는 한 번만 든다. */
    public List<Long> ids() {
        return List.copyOf(idsOf(body));
    }


    private static Set<Long> idsOf(JsonNode body) {
        Set<Long> found = new LinkedHashSet<>();
        JsonNode id = body.get("id");
        if (id != null && !id.isNull()) {
            found.add(numberOf(id));
        }
        JsonNode ids = body.get("ids");
        if (ids != null && !ids.isNull()) {
            if (!ids.isArray()) {
                throw new McpArgumentsRejected();
            }
            ids.forEach(each -> found.add(numberOf(each)));
        }
        return found;
    }


    private static long numberOf(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToLong()) {
            throw new McpArgumentsRejected();
        }
        return value.longValue();
    }


    /** 본문 지문 줄을 붙이는가. 없거나 null 이면 붙이지 않는다. */
    public boolean fingerprint() {
        JsonNode fingerprint = body.get("fingerprint");
        return fingerprint != null && fingerprint.isBoolean() && fingerprint.booleanValue();
    }


    /** 모델이 보낸 다른 칸을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "MemoryReadArguments[ids=" + ids() + "]";
    }
}
