package com.bifos.assistant.memory.application.dto;

import java.time.Instant;
import java.util.List;

/**
 * 종류로 찾은 문서 한 줄이다. 비서가 받는 칸이 이 넷뿐이다.
 *
 * @param kinds 그 문서에 붙은 종류의 key 전부
 */
public record MemoryKindsItem(Long id, String title, List<String> kinds, Instant updatedAt) {
    /** 제목과 종류를 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "MemoryKindsItem[id=" + id + "]";
    }
}
