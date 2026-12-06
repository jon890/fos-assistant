package com.bifos.assistant.memory.application;

import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.infra.MemoryRepository;
import java.security.SecureRandom;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 기억 항목의 주제 key 를 정한다. 모든 주제 문서가 key 를 가져 다른 문서가 {@code [[key]]} 로 가리킬 수 있다. 규칙은
 * {@code docs/features/memory/memory-capture-rules/design.md} 의 「주제 문서 한 꼴(PR2)」 이 갖는다.
 *
 * <p>기억 항목은 {@code memory-<번호>} 를 받고, 같은 주인과 collection 에 그 key 가 이미 있으면 짧은 무작위 꼬리를 붙인다. 지식 문서는 모델이나 사람이 준
 * key 를 그대로 쓰고, {@code memory-} 로 시작하는 새 key 는 기억 몫이라 받지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class MemoryTopicKeys {

    /** 기억 항목 key 의 접두다. */
    public static final String PREFIX = "memory-";
    private static final String TAIL_LETTERS = "abcdefghijklmnopqrstuvwxyz0123456789";
    private static final int TAIL_LENGTH = 6;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** 기억 몫의 key 인가. 지식 문서와 문서 API 가 새 key 로 받지 않는다. */
    public static boolean reserved(String documentKey) {
        return documentKey != null && documentKey.startsWith(PREFIX);
    }


    /**
     * 넣은 주제 문서인 기억 항목에 key 가 없으면 준다. 번호를 얻은 뒤 같은 트랜잭션에서 부른다. 지식 문서와 주제 문서가 아닌 줄, 이미 key 가 있는 줄은 그대로 둔다.
     */
    public static Memory ensure(MemoryRepository memories, Memory memory) {
        if (memory.id() == null || memory.documentKey() != null || memory.entryType() != MemoryEntryType.MEMORY
            || !MemoryTopics.personal(memory)) {
            return memory;
        }
        String key = PREFIX + memory.id();
        if (taken(memories, memory, key)) {
            key = key + "-" + tail();
        }
        memory.assignTopicKey(key);
        return memories.saveAndFlush(memory);
    }


    private static boolean taken(MemoryRepository memories, Memory memory, String key) {
        return memories.findUserDocumentId(memory.ownerUserId(), memory.collection(), key).isPresent();
    }


    private static String tail() {
        StringBuilder text = new StringBuilder(TAIL_LENGTH);
        for (int i = 0; i < TAIL_LENGTH; i++) {
            text.append(TAIL_LETTERS.charAt(RANDOM.nextInt(TAIL_LETTERS.length())));
        }
        return text.toString();
    }
}
