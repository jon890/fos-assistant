package com.bifos.assistant.memory.application.dto;

import java.time.Instant;
import java.util.List;

/** 검색이 내는 칸이다. {@code kinds} 는 그 문서에 붙은 종류의 key 이고, 비어 있으면 종류가 없다. 본문과 소유자 정보는 조회하지 않는다. */
public record MemorySearchItem(Long id, String title, int revision, Instant updatedAt, List<String> kinds) {
    /** 제목을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "MemorySearchItem[id=" + id + ", revision=" + revision + "]";
    }
}
