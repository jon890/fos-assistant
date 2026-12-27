package com.bifos.assistant.memory.application.dto;

import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.domain.entity.Memory;
import java.util.Set;

/**
 * 한 실행이 받을 수 있는 collection 이다(ADR-053).
 *
 * <p>범위 판정(USER 의 주인, GROUP 의 같은 그룹)과는 따로다. 이 값은 그 위에 collection 을 더 거른다.
 *
 * @param unrestricted 참이면 collection 을 거르지 않는다. 사용자가 자기 Memory 목록을 볼 때만 쓴다
 * @param collections 받는 collection 의 key
 * @param personalOnly 참이면 그룹 기억을 받지 않는다. 하루 정리 실행만 쓴다
 * @param nextStepHabits 이어서 할 일 습관 문서를 받는가. 사람이 시작하지 않은 일의 실행은 받지 않는다
 * @param linkedRecords 예매와 딸린 기록의 묶음을 받는가. 사람이 시작하지 않은 일의 실행은 받지 않고, 하루 정리는 끝난 묶음을 보관하려고 받는다
 */
public record MemoryAccess(boolean unrestricted, Set<String> collections, boolean personalOnly, boolean nextStepHabits, boolean linkedRecords) {

    public MemoryAccess {
        collections = Set.copyOf(collections);
    }


    /**
     * 하루 정리 실행의 범위다. 그 실행의 collection 집합의 요청자 개인 기억만 받는다. 집합은 요청자의 모든 영역이다. 비어 있으면 아무것도 받지 않는다. 습관 문서는 늘 받지 않는다.
     * 묶음은 받지만 읽기와 보관만 된다. 새로 쓰기는 {@code KnowledgeDocuments}, 고치기는 {@code MemoryCaptureLimit} 와 {@code KnowledgeDocuments},
     * {@code MemoryCaptureService}, 합치기는 {@code MemoryCaptureLimit} 와 {@code MemoryMerges}, 깨진 연결 고치기는 {@code MemoryLinks} 가 막는다.
     */
    public static MemoryAccess organize(Set<String> collections) {
        return new MemoryAccess(false, collections, true, false, true);
    }


    /** 조립과 검색이 그룹 기억을 고를 그룹 번호다. 개인 기억만 받으면 null 이다. */
    public Long groupScope(Long groupId) {
        return personalOnly ? null : groupId;
    }


    /** 아무것도 받지 않는다. 에이전트가 없거나 찾지 못한 실행이 이것이다. */
    public static MemoryAccess none() {
        return new MemoryAccess(false, Set.of(), false, true, true);
    }


    /** 사용자 본인이 화면에서 보는 범위다. 에이전트의 실행에는 쓰지 않는다. */
    public static MemoryAccess owner() {
        return new MemoryAccess(true, Set.of(), false, true, true);
    }


    public static MemoryAccess of(Set<String> collections) {
        return new MemoryAccess(false, collections, false, true, true);
    }


    /**
     * 사람이 시작하지 않은 일이면 습관 문서와 묶음을 뺀 범위를, 아니면 이 범위를 그대로 낸다({@code docs/features/proactive/next-step-habit/design.md} 의
     * 「사람이 없는 실행에서 습관 문서 빼기」, {@code docs/features/proactive/linked-change/design.md} 의 「사람이 없는 실행」).
     */
    public MemoryAccess startedBy(boolean fromUnattendedWork) {
        return fromUnattendedWork ? new MemoryAccess(unrestricted, collections, personalOnly, false, false) : this;
    }


    /** 받는 것이 하나도 없는가. */
    public boolean isEmpty() {
        return !unrestricted && collections.isEmpty();
    }


    public boolean allows(String collection) {
        return unrestricted || collections.contains(collection);
    }


    /** 문서 하나를 받는가. collection 과 습관 문서, 묶음인지를 함께 본다. 이미 있는 문서를 볼 때는 {@link #allows(String)} 대신 이것을 쓴다. */
    public boolean allows(Memory memory) {
        return allows(memory.collection()) && allowsKey(memory.documentKey());
    }


    /** 그 key 의 문서를 받거나 새로 쓸 수 있는가. key 가 없으면 참이다. */
    public boolean allowsKey(String documentKey) {
        return (nextStepHabits || !MemoryTopics.nextStepHabit(documentKey))
            && (linkedRecords || !MemoryTopics.linkedRecord(documentKey));
    }
}
