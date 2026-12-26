package com.bifos.assistant.instruction.application;

import com.bifos.assistant.instruction.domain.InstructionDocument;
import com.bifos.assistant.instruction.domain.InstructionEdition;
import com.bifos.assistant.instruction.domain.InstructionId;
import com.bifos.assistant.instruction.domain.InstructionReason;
import com.bifos.assistant.instruction.infra.repository.InstructionRepository;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.MemoryPlacement;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryRevision;
import com.bifos.assistant.memory.domain.type.MemoryChangeType;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.memory.infra.MemoryRevisionRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 지시문의 줄을 쓴다. 글을 쓰는 모든 트랜잭션은 판 번호 문서를 가장 먼저 잠그고, 글과 판 목록을 함께 바꾼다. 그래서 서로 다른 지시문의 저장도 차례로 된다.
 *
 * <p>개인 정보와 비밀값이 없는 글이라 평문으로 둔다.
 */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class InstructionStore {

    private static final String EDITION_TITLE = "지시문의 판";

    private final InstructionRepository instructions;
    private final MemoryRepository memories;
    private final MemoryRevisionRepository revisions;
    private final Clock clock;


    /** 판 번호 문서를 잠근다. 트랜잭션의 첫 읽기여야 그 뒤의 읽기가 잠근 뒤의 값을 본다. */
    Optional<Memory> lockEdition() {
        return instructions.lockDocument(InstructionId.EDITION_DOCUMENT);
    }


    /** 빈 판 번호 문서를 넣는다. 두 서버가 함께 넣으면 문서 key 의 유일 제약이 한쪽을 되돌린다. */
    Memory createEdition(InstructionEdition edition) {
        return insert(InstructionId.EDITION_DOCUMENT, EDITION_TITLE, edition.render());
    }


    /** 새 지시문 줄을 넣는다. 판 목록은 부르는 쪽이 고친다. */
    Memory create(InstructionId id, String title, InstructionDocument document) {
        return insert(id.documentKey(), title, document.render());
    }


    /**
     * 고치기 전의 글을 이력에 남기고 새 글로 바꾼다.
     *
     * @param userId 바꾼 사람. 배포가 바꿨으면 null 이다
     * @param reason 바꾼 까닭({@link InstructionReason})
     */
    void revise(Memory row, String content, Long userId, String reason) {
        Instant now = now();
        revisions.save(MemoryRevision.of(row, MemoryChangeType.UPDATED, userId, reason, now));
        row.revise(row.title(), content, "", null, row.retrieval(), null, now);
    }


    /** 그 줄에 사람이 저장하거나 되돌린 버전이 한 번이라도 있는가. */
    boolean savedByPerson(Memory row) {
        return revisions.findByIdMemoryIdOrderByIdRevisionAsc(row.id()).stream().anyMatch(revision -> InstructionReason.byPerson(revision.reason()));
    }


    private Memory insert(String documentKey, String title, String content) {
        return memories.saveAndFlush(Memory.accepted(MemoryScope.SERVICE, null, null, title, content,
            new MemoryPlacement(MemoryCollection.INSTRUCTIONS, MemoryRetrieval.SEARCH), null, now()).asDocument(documentKey));
    }


    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
