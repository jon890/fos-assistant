package com.bifos.assistant.memory.application.dto;

import java.util.List;

/**
 * 하루 정리의 재료인 깨진 연결 하나다. 본문의 {@code [[key]]} 가운데 그 사용자의 어느 주제 문서로도 풀리지 않는 key 를 가진 문서다
 * ({@code docs/features/memory/memory-topic-thread/design.md} 의 「하루 정리(PR2)」 의 깨진 연결 고치기).
 *
 * @param memoryId 그 문서 번호
 * @param title 그 문서 제목
 * @param keys 풀리지 않는 key. 본문에 나온 차례다
 */
public record BrokenLink(Long memoryId, String title, List<String> keys) {

    public BrokenLink {
        keys = List.copyOf(keys);
    }
}
