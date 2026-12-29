package com.bifos.assistant.instruction.infra.repository;

import com.bifos.assistant.instruction.domain.InstructionId;
import com.bifos.assistant.instruction.domain.InstructionReason;
import com.bifos.assistant.instruction.domain.StoredInstruction;
import com.bifos.assistant.instruction.infra.projection.InstructionLine;
import com.bifos.assistant.memory.domain.entity.Memory;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * {@code memory} 의 {@code SERVICE} 범위, collection {@code instructions} 의 줄만 다룬다.
 *
 * <p>모든 조회가 유일 색인이 있는 {@code service_document_key} 로 찾는다. 다른 칸으로 찾으면 잠그는 조회가 사용자의 기억까지 잠근다.
 */
public interface InstructionRepository extends Repository<Memory, Long> {

    String STORED = "select new com.bifos.assistant.instruction.domain.StoredInstruction(m.documentKey, m.revision, m.storedContent) from Memory m where ";


    /** 지금 판 번호다. 실행을 시작할 때마다 읽는다. 판 번호 문서가 없으면 비어 있다. */
    @Query("select m.revision from Memory m where m.serviceDocumentKey = '" + InstructionId.EDITION_DOCUMENT + "'")
    Optional<Integer> edition();


    /** 그 key 의 줄이다. 쿼리 하나로 읽어 판 번호 문서와 글이 서로 다른 때의 것으로 섞이지 않는다. */
    @Query(STORED + "m.serviceDocumentKey in :keys")
    List<StoredInstruction> storedWithKeys(@Param("keys") Collection<String> keys);


    /** 그 key 의 줄과 그 글을 저장한 기록이다. 쿼리 하나로 읽어 판 번호 문서와 글이 섞이지 않는다. */
    @Query("select new com.bifos.assistant.instruction.infra.projection.InstructionLine(" + """
            m.documentKey, m.revision, m.storedContent, m.acceptedAt, r.changedByUserId, r.changedAt, r.reason)
        from Memory m left join MemoryRevision r on r.id.memoryId = m.id and r.id.revision = m.revision - 1
        where m.serviceDocumentKey in :keys""")
    List<InstructionLine> linesWithKeys(@Param("keys") Collection<String> keys);


    /** 옛 모양 번호까지 모든 줄이다. */
    @Query(STORED + "m.serviceDocumentKey like '" + InstructionId.DOCUMENT_PREFIX + "%' order by m.serviceDocumentKey")
    List<StoredInstruction> stored();


    @Query("select m from Memory m where m.serviceDocumentKey = :key")
    Optional<Memory> document(@Param("key") String key);


    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Memory m where m.serviceDocumentKey = :key")
    Optional<Memory> lockDocument(@Param("key") String key);


    /** 그 줄이 물러난 버전마다의 까닭이다. 엔티티로 올리지 않아 이 두 칸만 있으면 읽는다. */
    @Query("select r.reason from MemoryRevision r, Memory m where r.id.memoryId = m.id and m.serviceDocumentKey = :key")
    List<String> reasons(@Param("key") String key);


    /** 그 지시문에 사람이 저장하거나 되돌린 버전이 한 번이라도 있는가. */
    default boolean savedByPerson(InstructionId id) {
        return reasons(id.documentKey()).stream().anyMatch(InstructionReason::byPerson);
    }
}
