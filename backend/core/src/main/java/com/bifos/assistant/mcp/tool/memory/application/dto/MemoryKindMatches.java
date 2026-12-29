package com.bifos.assistant.mcp.tool.memory.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 종류로 찾은 기억의 제목 한 페이지다. 번호가 큰 것부터다. */
public record MemoryKindMatches(List<Item> items, @Nullable String nextCursor) {

    /**
     * @param updatedAt 서비스 시간대의 시각. 모델이 그대로 옮길 수 있어 UTC 로 주지 않는다
     * @param undoUntil 이 문서를 만든 합치기를 {@code memory_undo} 로 되돌릴 수 있는 마지막 때. 되돌릴 합치기가 없으면 칸이 없다
     */
    public record Item(Long id, String title, List<String> kinds, @Nullable String updatedAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String undoUntil) {
    }
}
