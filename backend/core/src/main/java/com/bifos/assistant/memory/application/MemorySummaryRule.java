package com.bifos.assistant.memory.application;

import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 요약을 받지 않는 경로가 본문으로 요약을 정하는 규칙이다({@code docs/features/memory/memory/design.md} 의 「요약 규칙」). */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class MemorySummaryRule {

    /**
     * 개인 범위의 승인된 사실이고 꺼내는 방식이 {@code SEARCH} 이며 대체되지 않았고 본문이 {@link Memory#SUMMARY_MAX} 자 이하이면 본문을, 아니면 빈
     * 글을 낸다. 화면 경로(만들기, 고치기)와 요약 칸이 {@code NULL} 인 줄을 고치는 경로가 함께 쓴다.
     *
     * @param content 적용할 본문. 고치는 경로는 새 본문이다
     * @param retrieval 적용할 꺼내는 방식
     */
    static String summaryOf(Memory memory, String content, MemoryRetrieval retrieval) {
        boolean target = memory.scope() == MemoryScope.USER
            && memory.entryType() == MemoryEntryType.MEMORY
            && memory.status() == MemoryStatus.ACCEPTED
            && retrieval == MemoryRetrieval.SEARCH
            && memory.supersededByMemoryId() == null
            && content.length() <= Memory.SUMMARY_MAX;
        return target ? content : "";
    }
}
