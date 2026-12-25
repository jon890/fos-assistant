package com.bifos.assistant.mcp.tool.memory.application.dto;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import com.bifos.assistant.mcp.registry.domain.ToolField.Nulls;
import com.bifos.assistant.mcp.tool.memory.domain.MemoryKindArguments;
import com.bifos.assistant.memory.domain.type.MemoryKind;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * {@code memory_search} 의 인자다. {@code query} 와 {@code kinds} 는 정확히 하나만 받는다. 사용자와 영역을 받는 칸은 없다. 검색 범위는 origin 실행에서만 정한다.
 *
 * @param cursor 앞 페이지가 준 위치. 읽을 수 있는지는 도구가 본다
 */
public record MemorySearchArguments(
    @ToolField(minLength = 1, maxLength = 200) @Nullable String query,
    @ToolField(value = MemoryKindArguments.DESCRIPTION, minItems = 1, maxItems = MemoryKindArguments.MAX, uniqueItems = true) @Nullable List<MemoryKind> kinds,
    @ToolField(min = 1, max = 50, defaults = "10") int limit,
    @ToolField(minLength = 1, maxLength = 200, asGiven = true, nulls = Nulls.REJECTED) @Nullable String cursor) {

    /** @throws McpArgumentsRejected 글로 찾을지 종류로 찾을지 정할 수 없을 때 */
    public MemorySearchArguments {
        if ((query == null) == (kinds == null)) {
            throw new McpArgumentsRejected();
        }
    }


    /** 찾는 글과 종류를 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "MemorySearchArguments[limit=" + limit + "]";
    }
}
