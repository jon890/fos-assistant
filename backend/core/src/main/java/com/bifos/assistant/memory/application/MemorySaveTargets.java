package com.bifos.assistant.memory.application;

import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.domain.StoredMemoryText;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemorySaveFit;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * {@code memory_remember} 와 {@code knowledge_write} 가 함께 쓰는 저장 대상 판정이다. 새 줄을 만들기 전의 같은 글 검사와 번호로 고칠 줄의 판정을 갖는다. 계약은
 * {@code docs/features/memory/career-doc-types/design.md} 의 「같은 글 검사」, 「저장 결과」 가 갖는다.
 *
 * <p>부르는 쪽이 주인 줄을 잠근 트랜잭션 안에서 부른다. 비교할 글은 엔티티로 올리지 않고 읽고, 찾은 줄은 쓰기 잠금으로 다시 읽어 여전히 같은지 본다(rule-68).
 */
@Component
@RequiredArgsConstructor
class MemorySaveTargets {
    private static final Set<MemoryStatus> UNSETTLED = Set.of(MemoryStatus.FORGOTTEN, MemoryStatus.REJECTED, MemoryStatus.PROPOSED);

    private final MemoryRepository memories;
    private final MemoryTexts texts;
    private final MemoryMerges merges;


    /**
     * 새로 만들려는 제목과 본문이 같은 요청자의 받아들인 기억이나 문서다. 이번에 대신할 {@code replaces} 의 줄은 뺀다. 그래서 본문을 그대로 두고 영역만 옮길 수 있다.
     * 여럿이면 쓰는 중, 보관이나 대체, 그 실행이 받지 않는 영역 순으로 하나를 낸다.
     *
     * <p>이어서 할 일 습관 문서와 예매의 묶음은 같은 종류하고만 비교한다. 기준은 비슷한 주제 검사와 함께 쓰는 {@link MemoryTopics#comparable} 이 갖는다.
     *
     * @param documentKey 새 문서의 key. 기억처럼 key 를 받지 않는 글은 null 이다
     */
    Optional<Memory> sameText(
        CurrentUser user, MemoryAccess access, String documentKey, String title, String content, Collection<Long> replaces) {
        return lockedWithText(user, title, content, Set.of(MemoryStatus.ACCEPTED)).stream()
            .filter(memory -> MemoryTopics.comparable(memory.documentKey(), documentKey))
            .filter(memory -> !(replaces.contains(memory.id()) && merges.replaceable(user, access, memory, null, documentKey)))
            .min(Comparator.comparing((Memory memory) -> preference(fit(user, access, memory))).thenComparing(Memory::id));
    }


    /** 제목과 본문이 같은 기억 가운데 지우기 대기, 거절, 승인 전 제안이다. 번호 순이다. */
    List<Memory> unsettledText(CurrentUser user, String title, String content) {
        return lockedWithText(user, title, content, UNSETTLED).stream()
            .filter(memory -> memory.entryType() == MemoryEntryType.MEMORY)
            .toList();
    }


    /** 같은 글로 찾은 줄의 판정이다. 기억과 문서를 가리지 않는다. */
    static MemorySaveFit fit(CurrentUser user, MemoryAccess access, Memory memory) {
        if (memory.scope() != MemoryScope.USER || !Objects.equals(memory.ownerUserId(), user.id())
            || !MemoryTopics.topicEntry(memory.entryType(), memory.collection())
            || memory.status() != MemoryStatus.ACCEPTED || !memory.readable() || !access.allows(memory)) {
            return MemorySaveFit.HIDDEN;
        }
        if (memory.supersededByMemoryId() != null) {
            return MemorySaveFit.SUPERSEDED;
        }
        return memory.retrieval() == MemoryRetrieval.ARCHIVE ? MemorySaveFit.ARCHIVED : MemorySaveFit.WRITABLE;
    }


    /** 번호로 고칠 줄의 판정이다. {@code handled} 는 부른 도구가 고치는 종류다. */
    static MemorySaveFit fit(CurrentUser user, MemoryAccess access, Memory memory, MemoryEntryType handled) {
        MemorySaveFit fit = fit(user, access, memory);
        return fit == MemorySaveFit.WRITABLE && memory.entryType() != handled ? MemorySaveFit.OTHER_TOOL : fit;
    }


    /** 잠가 읽은 줄의 종류를 그 목록으로 바꾼다. 판 번호, 고친 때, 이전 판, 출처 표시는 바꾸지 않는다. 바뀐 것이 있으면 참이다. */
    boolean replaceKinds(Memory locked, MemoryKinds next) {
        if (locked.kinds().equals(next)) {
            return false;
        }
        memories.updateKinds(locked.id(), next);
        locked.kinds(next);
        return true;
    }


    private List<Memory> lockedWithText(CurrentUser user, String title, String content, Set<MemoryStatus> statuses) {
        return memories.findPersonalTopicTexts(user.id(), statuses).stream()
            .filter(stored -> texts.open(stored).filter(text -> title.equals(text.title()) && content.equals(text.content())).isPresent())
            .map(StoredMemoryText::memoryId)
            .flatMap(id -> memories.findByIdForUpdate(id).stream())
            .filter(memory -> statuses.contains(memory.status()) && memory.readable()
                && title.equals(memory.title()) && content.equals(memory.content()))
            .toList();
    }


    private static int preference(MemorySaveFit fit) {
        return switch (fit) {
            case WRITABLE, OTHER_TOOL -> 0;
            case ARCHIVED, SUPERSEDED -> 1;
            case HIDDEN -> 2;
        };
    }
}
