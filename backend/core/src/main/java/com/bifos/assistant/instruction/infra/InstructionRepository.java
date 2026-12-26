package com.bifos.assistant.instruction.infra;

import com.bifos.assistant.instruction.domain.InstructionId;
import com.bifos.assistant.instruction.domain.StoredInstruction;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.entity.Memory;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** {@code memory} 의 {@code SERVICE} 범위, collection {@code instructions} 의 줄만 다룬다. */
public interface InstructionRepository extends Repository<Memory, Long> {

    String INSTRUCTION = "m.scope = com.bifos.assistant.memory.domain.type.MemoryScope.SERVICE"
        + " and m.collection = '" + MemoryCollection.INSTRUCTIONS + "'";

    String STORED = "select new com.bifos.assistant.instruction.domain.StoredInstruction(m.documentKey, m.revision, m.storedContent) from Memory m where ";


    /** 지금 판 번호다. 실행을 시작할 때마다 읽는다. 판 번호 문서가 없으면 비어 있다. */
    @Query("select m.revision from Memory m where " + INSTRUCTION + " and m.documentKey = '" + InstructionId.EDITION_DOCUMENT + "'")
    Optional<Integer> edition();


    /** 그 key 의 줄이다. 쿼리 하나로 읽어 판 번호 문서와 글이 서로 다른 때의 것으로 섞이지 않는다. */
    @Query(STORED + INSTRUCTION + " and m.documentKey in :keys")
    List<StoredInstruction> storedWithKeys(@Param("keys") Collection<String> keys);


    /** 옛 모양 번호까지 모든 줄이다. */
    @Query(STORED + INSTRUCTION + " order by m.documentKey")
    List<StoredInstruction> stored();


    @Query("select m from Memory m where " + INSTRUCTION + " and m.documentKey = :key")
    Optional<Memory> document(@Param("key") String key);


    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Memory m where " + INSTRUCTION + " and m.documentKey = :key")
    Optional<Memory> lockDocument(@Param("key") String key);
}
