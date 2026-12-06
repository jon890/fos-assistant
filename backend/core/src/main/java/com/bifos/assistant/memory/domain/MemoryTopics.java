package com.bifos.assistant.memory.domain;

import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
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


    /** 기억 몫의 key 인가. 지식 문서와 문서 API 가 새 key 로 받지 않는다. */
    public static boolean reservedKey(String documentKey) {
        return documentKey != null && documentKey.startsWith(KEY_PREFIX);
    }


    /**
     * 개인 맥락 층의 주제 문서인가. 요청자의 받아들인 기억 항목이거나 개인 지식 문서이고, 대체되지 않았다. 보관한 문서도 든다. 제안, 거절, 지우기 대기, 그룹 기억,
     * 사람의 다른 문서, 작업 지식은 아니다.
     */
    public static boolean personal(Memory memory) {
        return memory.scope() == MemoryScope.USER
            && memory.status() == MemoryStatus.ACCEPTED
            && memory.supersededByMemoryId() == null
            && (memory.entryType() == MemoryEntryType.MEMORY && !MemoryCollection.TASK_KNOWLEDGE.equals(memory.collection())
                || memory.entryType() == MemoryEntryType.DOCUMENT && MemoryCollection.KNOWLEDGE.key().equals(memory.collection()));
    }
}
