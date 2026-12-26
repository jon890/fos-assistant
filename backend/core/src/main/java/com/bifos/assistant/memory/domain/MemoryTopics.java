package com.bifos.assistant.memory.domain;

import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import java.util.Objects;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 개인 맥락 층의 주제 문서 판정이다. 뜻은 {@code docs/features/memory/memory-capture-rules/design.md} 의 「주제 문서의 범위」 가 갖는다. 질의 쪽 꼴은
 * {@code MemoryQueries.activePersonalTopics} 가 같은 조건을 쓴다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class MemoryTopics {

    /** 기억 항목 key 의 접두다. 기억 항목은 {@code memory-<번호>} 를 받는다. */
    public static final String KEY_PREFIX = "memory-";

    /**
     * 이어서 할 일 습관 문서의 key 접두다. 뜻은 {@code docs/features/proactive/next-step-habit/design.md} 의 「습관 문서의 형식」 이 갖는다. 서버는 앞머리만
     * 보고 문서에 적힌 상태는 읽지 않는다.
     */
    public static final String NEXT_STEP_KEY_PREFIX = "next-step-";

    /**
     * 예매나 구매 하나와 딸린 기록을 묶은 문서의 key 접두다. 뜻은 {@code docs/features/proactive/linked-change/design.md} 의 「묶음의 형식」 이 갖는다. 서버는 앞머리만
     * 보고 본문의 금액이나 시각, 상태는 읽지 않는다.
     */
    public static final String LINKED_RECORD_KEY_PREFIX = "linked-record-";


    /** 기억 몫의 key 인가. 지식 문서와 문서 API 가 새 key 로 받지 않는다. */
    public static boolean reservedKey(String documentKey) {
        return documentKey != null && documentKey.startsWith(KEY_PREFIX);
    }


    /** 이어서 할 일 습관 문서의 key 인가. 문서가 아니면(key 가 없으면) 거짓이다. */
    public static boolean nextStepHabit(String documentKey) {
        return documentKey != null && documentKey.startsWith(NEXT_STEP_KEY_PREFIX);
    }


    /** 예매나 구매와 딸린 기록을 묶은 문서의 key 인가. 문서가 아니면(key 가 없으면) 거짓이다. */
    public static boolean linkedRecord(String documentKey) {
        return documentKey != null && documentKey.startsWith(LINKED_RECORD_KEY_PREFIX);
    }


    /**
     * 두 글을 같은 글이나 비슷한 글로 견줄 수 있는가. 습관 문서는 습관 문서끼리, 묶음은 묶음끼리, 나머지 글은 나머지끼리만 견준다. 낱말이나 글이 같아도 쓰임이 달라,
     * 섞으면 습관이나 묶음을 저장했다고 답하고 만들지 않는다. 기억처럼 key 를 받지 않는 새 글은 null 이다. 따로 두는 종류가 늘면 여기에 더한다.
     */
    public static boolean comparable(String documentKey, String otherKey) {
        return nextStepHabit(documentKey) == nextStepHabit(otherKey) && linkedRecord(documentKey) == linkedRecord(otherKey);
    }


    /** 습관 문서나 묶음의 key 인가. 정비 규칙, 깨진 연결 고치기, 프로필 나누기처럼 본문을 스스로 바꾸거나 치우는 길이 둘을 함께 뺀다. */
    public static boolean guarded(String documentKey) {
        return nextStepHabit(documentKey) || linkedRecord(documentKey);
    }


    /**
     * 개인 맥락 층의 주제 문서인가. 요청자의 받아들인 기억 항목이거나 작업 지식 밖의 개인 문서이고, 대체되지 않았다. 사람이 화면에서 쓴 문서와 가져온 문서도 든다
     * ({@code docs/features/memory/memory-topic-thread/design.md} 의 「주제 문서 범위 넓히기(PR1)」). 보관한 문서도 든다. 제안, 거절, 지우기 대기, 그룹 기억,
     * 출처 원문, 작업 지식은 아니다.
     */
    public static boolean personal(Memory memory) {
        return memory.scope() == MemoryScope.USER
            && memory.status() == MemoryStatus.ACCEPTED
            && memory.supersededByMemoryId() == null
            && topicEntry(memory.entryType(), memory.collection());
    }


    /** 그 사용자의 그 collection 들에 남은 제안(개인 범위의 {@code PROPOSED} 줄)인가. */
    public static boolean proposal(Memory memory, Long userId, Set<String> collections) {
        return memory.scope() == MemoryScope.USER && Objects.equals(memory.ownerUserId(), userId)
            && memory.status() == MemoryStatus.PROPOSED && collections.contains(memory.collection());
    }


    /** 그 종류와 collection 의 개인 줄이 주제 문서가 될 수 있는가. 기억 항목과 문서이고 작업 지식 밖이다. 요약을 받는 범위도 이것이다. */
    public static boolean topicEntry(MemoryEntryType entryType, String collection) {
        return (entryType == MemoryEntryType.MEMORY || entryType == MemoryEntryType.DOCUMENT) && topicCollection(collection);
    }


    /** 주제 문서를 둘 수 있는 collection 인가. 작업 지식만 아니다. */
    public static boolean topicCollection(String collection) {
        return !MemoryCollection.TASK_KNOWLEDGE.equals(collection);
    }
}
