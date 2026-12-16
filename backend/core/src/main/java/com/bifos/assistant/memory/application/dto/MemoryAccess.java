package com.bifos.assistant.memory.application.dto;

import java.util.Set;

/**
 * 한 실행이 받을 수 있는 collection 이다(ADR-053).
 *
 * <p>범위 판정(USER 의 주인, GROUP 의 같은 그룹)과는 따로다. 이 값은 그 위에 collection 을 더 거른다.
 *
 * @param unrestricted 참이면 collection 을 거르지 않는다. 사용자가 자기 Memory 목록을 볼 때만 쓴다
 * @param collections 받는 collection 의 key
 * @param personalOnly 참이면 그룹 기억을 받지 않는다. 하루 정리 실행만 쓴다
 */
public record MemoryAccess(boolean unrestricted, Set<String> collections, boolean personalOnly) {

    public MemoryAccess {
        collections = Set.copyOf(collections);
    }


    public MemoryAccess(boolean unrestricted, Set<String> collections) {
        this(unrestricted, collections, false);
    }


    /**
     * 하루 정리 실행의 범위다. 그 실행의 collection 집합의 요청자 개인 기억만 받는다. 전체 실행은 기본 비서가 받는 개인 영역 전부, 그 밖의 실행은 영역 하나다
     * (ADR-20261214 / memory-organize-all-areas). 비어 있으면 아무것도 받지 않는다.
     */
    public static MemoryAccess organize(Set<String> collections) {
        return new MemoryAccess(false, collections, true);
    }


    /** 조립과 검색이 그룹 기억을 고를 그룹 번호다. 개인 기억만 받으면 null 이다. */
    public Long groupScope(Long groupId) {
        return personalOnly ? null : groupId;
    }


    /** 아무것도 받지 않는다. 커넥터 에이전트와 에이전트를 알 수 없는 실행이 이것이다. */
    public static MemoryAccess none() {
        return new MemoryAccess(false, Set.of());
    }


    /** 사용자 본인이 화면에서 보는 범위다. 에이전트의 실행에는 쓰지 않는다. */
    public static MemoryAccess owner() {
        return new MemoryAccess(true, Set.of());
    }


    public static MemoryAccess of(Set<String> collections) {
        return new MemoryAccess(false, collections);
    }


    /** 받는 것이 하나도 없는가. */
    public boolean isEmpty() {
        return !unrestricted && collections.isEmpty();
    }


    public boolean allows(String collection) {
        return unrestricted || collections.contains(collection);
    }
}
