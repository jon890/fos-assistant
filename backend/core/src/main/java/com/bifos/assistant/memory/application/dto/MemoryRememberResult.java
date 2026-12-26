package com.bifos.assistant.memory.application.dto;

import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.entity.Memory;
import java.util.List;

/**
 * {@code memory_remember} 한 번의 결과와 그 항목 번호다.
 *
 * @param memoryId 만들거나 고치거나 이미 있던 항목의 번호. 저장하지 않은 결과면 null 이다
 * @param replaced 새 항목이 대신한 옛 항목 번호. 제안이면 받아들일 때 대신할 번호다. 합치기가 아니면 빈 목록이다
 * @param notReplaced 대신하지 못한 번호. 까닭은 가리지 않는다(docs/features/memory/memory/spec.md 의 DECISION27)
 * @param kinds 저장한 뒤 그 항목의 종류. 저장하지 않은 결과면 비어 있다
 */
public record MemoryRememberResult(MemoryRememberOutcome outcome, Long memoryId, List<Long> replaced, List<Long> notReplaced, MemoryKinds kinds) {

    public MemoryRememberResult {
        replaced = replaced == null ? List.of() : List.copyOf(replaced);
        notReplaced = notReplaced == null ? List.of() : List.copyOf(notReplaced);
    }


    public MemoryRememberResult(MemoryRememberOutcome outcome, Long memoryId, List<Long> replaced, List<Long> notReplaced) {
        this(outcome, memoryId, replaced, notReplaced, MemoryKinds.NONE);
    }


    /** 그 줄을 저장했거나 이미 저장돼 있던 결과다. 지금 종류를 함께 알린다. */
    public static MemoryRememberResult saved(MemoryRememberOutcome outcome, Memory memory) {
        return new MemoryRememberResult(outcome, memory.id(), List.of(), List.of(), memory.kinds());
    }


    public MemoryRememberResult(MemoryRememberOutcome outcome, Long memoryId) {
        this(outcome, memoryId, List.of(), List.of());
    }


    public static MemoryRememberResult of(MemoryRememberOutcome outcome) {
        return new MemoryRememberResult(outcome, null);
    }
}
