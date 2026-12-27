package com.bifos.assistant.memory.application;

import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryRevision;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRevisionRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 개인 맥락 주제 문서(기억과 개인 지식 문서)를 보관하고 되살린다. 규칙은 {@code docs/features/memory/memory-capture-rules/design.md} 의 「목록, 이력, 보관
 * API」 가 갖는다.
 *
 * <p>보관은 꺼내는 방식을 {@code ARCHIVE} 로 바꾸는 버전 하나다. 되살리면 보관 전 값({@code SEARCH} 나 {@code ALWAYS})으로 돌린다. 제목, 요약, 본문과
 * 출처 표시는 바꾸지 않는다. 요약은 매 실행의 요약 구역에 들므로 되살리면 그대로 다시 든다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MemoryArchiving {

    private final MemoryRepository memories;
    private final MemoryRevisionRepository revisions;
    private final MemoryService memoryService;
    private final MemoryRevisionWriter revisionWriter;


    /** 화면의 보관이다. 주인의 개인 맥락 주제 문서만 받는다. 아니면 MEMORY_NOT_FOUND 다. */
    @Transactional
    public Memory archive(CurrentUser user, Long id) {
        return place(user, requireOwnTopic(user, id), true);
    }


    /** 화면의 되살리기다. 주인의 개인 맥락 주제 문서만 받는다. 아니면 MEMORY_NOT_FOUND 다. */
    @Transactional
    public Memory restore(CurrentUser user, Long id) {
        return place(user, requireOwnTopic(user, id), false);
    }


    /**
     * 그 실행이 다룰 수 있는 요청자의 개인 맥락 주제 문서를 쓰기 잠금으로 읽는다. 받지 않는 collection 이거나 풀지 못하는 줄이면 비어 있다.
     * {@code knowledge_archive} 가 쓴다.
     */
    @Transactional
    public Optional<Memory> lockedTopic(CurrentUser user, MemoryAccess access, Long id) {
        return memories.findByIdForUpdate(id)
            .filter(memory -> ownTopic(user, memory) && memory.readable() && access.allows(memory));
    }


    /**
     * 사람이 되살린 그대로인 문서인가. 지금 보관이 아니고, 마지막으로 보관이던 버전의 제목과 본문이 지금과 같으면 참이다. 되살리기와 보관 직후의 되돌리기가 모두
     * 여기 든다. 정비 규칙과 하루 정리는 이런 문서를 다시 보관하지 않는다. 되살린 뒤 제목이나 본문을 고쳤으면(새 마감이 생긴 것 포함) 거짓이라 다시 자동 보관
     * 대상이다(설계 DECISION24). 그 보관 버전을 풀지 못하거나 지우기로 값이 빈 글로 확정됐으면 바뀌었는지 모르므로 참이다.
     */
    public boolean restoredUnchanged(Memory memory) {
        if (memory.retrieval() == MemoryRetrieval.ARCHIVE) {
            return false;
        }
        List<MemoryRevision> history = revisions.findByIdMemoryIdOrderByIdRevisionAsc(memory.id());
        for (int i = history.size() - 1; i >= 0; i--) {
            MemoryRevision revision = history.get(i);
            if (revision.retrieval() == MemoryRetrieval.ARCHIVE) {
                return !revision.readable() || revision.blanked()
                    || revision.title().equals(memory.title()) && revision.content().equals(memory.content());
            }
        }
        return false;
    }


    /**
     * 정비 작업의 규칙 보관이다. 사람 없이 잠근 문서를 보관 버전 하나로 바꾼다. 개인 맥락 주제 문서가 아니거나, 이미 보관했거나, 풀 수 없으면 바꾸지 않고 거짓이다.
     *
     * @param reason 보관 전 값을 남기는 버전의 바뀐 까닭
     */
    @Transactional
    public boolean archiveByRule(Memory locked, String reason) {
        if (!MemoryTopics.personal(locked) || locked.retrieval() == MemoryRetrieval.ARCHIVE || !locked.readable()) {
            return false;
        }
        revisionWriter.revise(null, locked, locked.title(), locked.content(), locked.summary(), MemoryRetrieval.ARCHIVE, reason);
        return true;
    }


    /**
     * 잠근 줄의 보관 상태를 바꾼다. 이미 그 상태면 그대로 둔다.
     *
     * @param archived 참이면 보관, 거짓이면 되살리기
     */
    Memory place(CurrentUser user, Memory locked, boolean archived) {
        boolean now = locked.retrieval() == MemoryRetrieval.ARCHIVE;
        if (now == archived) {
            return locked;
        }
        MemoryRetrieval next = archived ? MemoryRetrieval.ARCHIVE : retrievalBeforeArchive(locked);
        return memoryService.revise(user, locked, locked.content(), locked.summary(), next);
    }


    /** 보관 전 꺼내는 방식이다. 가장 최근의 보관이 아닌 버전 기록에서 읽고, 없으면 SEARCH 다. */
    private MemoryRetrieval retrievalBeforeArchive(Memory memory) {
        List<MemoryRevision> history = revisions.findByIdMemoryIdOrderByIdRevisionAsc(memory.id());
        for (int i = history.size() - 1; i >= 0; i--) {
            MemoryRetrieval retrieval = history.get(i).retrieval();
            if (retrieval != MemoryRetrieval.ARCHIVE) {
                return retrieval;
            }
        }
        return MemoryRetrieval.SEARCH;
    }


    private Memory requireOwnTopic(CurrentUser user, Long id) {
        Memory memory = memories.findByIdForUpdate(id).filter(found -> ownTopic(user, found))
            .orElseThrow(() -> new ApiException(ErrorCode.MEMORY_NOT_FOUND, "no such memory"));
        if (!memory.readable()) {
            throw new ApiException(ErrorCode.MEMORY_ENCRYPTION_UNAVAILABLE, "the memory cannot be opened");
        }
        return memory;
    }


    private static boolean ownTopic(CurrentUser user, Memory memory) {
        return MemoryTopics.personal(memory) && Objects.equals(memory.ownerUserId(), user.id());
    }
}
