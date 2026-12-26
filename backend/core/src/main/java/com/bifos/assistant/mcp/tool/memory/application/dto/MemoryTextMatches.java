package com.bifos.assistant.mcp.tool.memory.application.dto;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** 글로 찾은 기억의 제목 한 페이지다. 관련도 순이다. */
public record MemoryTextMatches(List<Item> items, @Nullable String nextCursor) {

    /** @param updatedAt 서비스 시간대의 시각. 모델이 그대로 옮길 수 있어 UTC 로 주지 않는다 */
    public record Item(Long id, String title, int revision, @Nullable String updatedAt, List<String> kinds) {
    }
}
