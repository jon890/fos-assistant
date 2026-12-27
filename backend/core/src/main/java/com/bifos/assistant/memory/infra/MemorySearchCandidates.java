package com.bifos.assistant.memory.infra;

import com.bifos.assistant.memory.domain.MemorySearchCandidate;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

/**
 * {@code memory_search} 의 후보를 읽는다. 권한 조건은 {@link MemoryQueries#injectable} 을 그대로 건다.
 *
 * <p>제목과 본문은 암호문이라 질의가 직접 고르지 않는다. 엔티티를 읽어 앱에서 푼다(ADR-20261103 / memory-encryption).
 * 풀지 못한 줄은 뺀다. 가린 기억은 부르는 쪽이 준 실행용 읽기로 바꾸거나 뺀다.
 */
@Component
@RequiredArgsConstructor
public class MemorySearchCandidates {

    private final MemoryRepository memories;


    /**
     * @param collections 실행이 받는 collection. null 이면 거르지 않는다
     * @param executionView 실행에 보낼 글로 바꾸는 읽기. 가린 기억을 가린 글의 복사본으로 바꾸거나 뺀다
     */
    public List<MemorySearchCandidate> candidatesFor(
        Long userId, Long groupId, Set<String> collections, UnaryOperator<List<Memory>> executionView) {
        return executionView.apply(memories.findAll(
            MemoryQueries.injectable(userId, groupId, MemoryRetrieval.SEARCH, collections),
            Sort.by("id"))
            .stream()
            .filter(Memory::readable)
            .toList())
            .stream()
            .map(memory -> new MemorySearchCandidate(
                memory.id(),
                memory.title(),
                memory.content(),
                memory.revision(),
                memory.updatedAt(),
                memory.scope(),
                memory.stored().ownerId(),
                memory.heldView(),
                memory.kinds()))
            .toList();
    }


    /**
     * 그 사용자의 쓰는 중인 개인 기억과 문서를 번호 내림차순으로 낸다. 종류로 찾기가 쓴다.
     *
     * @param collections 실행이 받는 collection. null 이면 거르지 않는다
     */
    public List<Memory> personalNewestFirst(Long userId, Set<String> collections) {
        return memories.findAll(MemoryQueries.activePersonalTopics(userId, collections), Sort.by("id").descending());
    }
}
