package com.bifos.assistant.memory.application;

import com.bifos.assistant.memory.application.dto.BrokenLink;
import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.infra.MemoryQueries;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.profilehold.application.MemoryExecutionReads;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 주제 문서 본문의 {@code [[key]]} 가운데 풀리지 않는 것을 찾는다. 하루 정리가 그 문서를 재료로 받고, 그 문서의 고치기만 출처 없이 받는다
 * ({@code docs/features/memory/memory-topic-thread/design.md} 의 「하루 정리(PR2)」 의 깨진 연결 고치기, 스펙 DECISION14).
 *
 * <p>풀린다는 것은 그 사용자의 어느 개인 주제 문서(보관 포함)가 그 key 를 쓰거나, 되돌릴 수 있는 합치기의 옛 key 라 합친 문서로 풀린다는 뜻이다. 그 실행이 받지 않는
 * 영역의 문서로 풀려도 풀린 것이다. 다른 에이전트는 그 연결을 연다. 판정은 칸에 남기지 않고 부를 때마다 지금 본문으로 다시 계산한다.
 */
@Component
@RequiredArgsConstructor
public class MemoryLinks {

    private final MemoryRepository memories;
    private final MemoryMerges merges;
    private final MemoryExecutionReads executionReads;


    /** 그 사용자의 그 영역들의 쓰는 중 개인 주제 문서 가운데 깨진 연결이 있는 것을 번호 순으로 낸다. 풀리지 않는 본문과 가림이 있는 기억, 습관 문서와 묶음은 뺀다. */
    public List<BrokenLink> brokenIn(Long userId, Set<String> collections) {
        if (collections.isEmpty()) {
            return List.of();
        }
        // 프로필로 옮기는 중인 기억(가림)은 정리의 다른 재료처럼 통째로 뺀다. 원래 제목과 key 가 모델 입력에 나가지 않게 한다
        return executionReads.withoutHeld(memories.findAll(MemoryQueries.activePersonalTopics(userId, collections)).stream()
            .filter(memory -> memory.readable() && !MemoryTopics.guarded(memory.documentKey()))
            .sorted((left, right) -> Long.compare(left.id(), right.id()))
            .toList()).stream()
            .map(memory -> new BrokenLink(memory.id(), memory.title(), brokenKeysOf(memory)))
            .filter(link -> !link.keys().isEmpty())
            .toList();
    }


    /** 그 번호가 그 사용자의 그 영역들 안 쓰는 중 개인 주제 문서이고 습관 문서나 묶음이 아니고 가림이 없으며 깨진 연결이 있는가. 하루 정리의 고치기 판정이 쓴다. 부르는 쪽이 주인을 잠근 뒤 부른다. */
    public boolean fixable(Long userId, Collection<String> collections, Long memoryId) {
        return memories.findById(memoryId)
            .filter(memory -> memory.scope() == MemoryScope.USER && Objects.equals(memory.ownerUserId(), userId))
            .filter(memory -> MemoryTopics.personal(memory) && memory.readable() && collections.contains(memory.collection()))
            .filter(memory -> !executionReads.held(memory) && !MemoryTopics.guarded(memory.documentKey()))
            .map(memory -> !brokenKeysOf(memory).isEmpty())
            .orElse(false);
    }


    /** 그 문서 본문에서 풀리지 않는 key 다. 본문에 나온 차례이고 같은 key 는 한 번이다. 풀이처럼 앞의 {@link KnowledgeDocuments#MAX_LINKS} 개만 본다. */
    List<String> brokenKeysOf(Memory memory) {
        Set<String> keys = new LinkedHashSet<>();
        Matcher matcher = KnowledgeDocuments.LINK.matcher(memory.content());
        while (matcher.find() && keys.size() < KnowledgeDocuments.MAX_LINKS) {
            keys.add(matcher.group(1));
        }
        return keys.stream().filter(key -> !resolves(memory.ownerUserId(), key)).toList();
    }


    private boolean resolves(Long userId, String key) {
        return memories.findByScopeAndOwnerUserIdAndDocumentKeyOrderByIdAsc(MemoryScope.USER, userId, key).stream().anyMatch(MemoryTopics::personal)
            || merges.resolveOldKey(userId, key).isPresent();
    }
}
