package com.bifos.assistant.memory.infra.repository;

import com.bifos.assistant.memory.domain.MemoryEmbeddingSource;
import com.bifos.assistant.memory.domain.MemoryEmbeddingStamp;
import com.bifos.assistant.memory.domain.MemoryEmbeddingVector;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryEmbedding;
import com.bifos.assistant.memory.infra.MemoryQueries;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 기억 항목 줄의 벡터 칸({@code embedding_model}, {@code embedding_fingerprint}, {@code embedding_vector})을 읽고 쓴다(ADR-20261202 /
 * table-drop-steps). 칸은 {@link MemoryEmbedding} 이 매핑한다. 세 칸은 함께 채우고 함께 비운다.
 *
 * <p>{@link MemoryRepository} 가 이 인터페이스를 이어받아 Spring Data 가 쿼리를 만든다. 같은 엔티티에 저장소를 둘 두면 엔티티로 저장소를 찾는
 * Spring Data 의 조회가 어느 쪽을 낼지 정해지지 않아, 벡터 쿼리만 이 이름으로 나눠 주입받는다.
 *
 * <p>임베딩 대상은 {@code ACCEPTED}, 꺼내는 방식 {@code SEARCH}, 출처 원문이 아닌 항목이다. 제목과 본문은 암호문이라 엔티티를 읽어 앱에서 풀고, 풀지 못한 줄은 뺀다(ADR-20261103 / memory-encryption).
 * 다른 항목이 대신한 항목({@code superseded_by_memory_id} 가 찬 줄)도 빠진다. 이미 있던 그 항목의 벡터는 다음 주기의 정리가 비운다.
 */
public interface MemoryEmbeddingRepository {

    /** 세 칸이 모두 찬 줄만 벡터가 있는 것으로 본다. 직접 고쳐 한 칸만 빈 줄이 읽기를 깨뜨리지 않게 한다. */
    String HAS_VECTOR = " m.model is not null and m.fingerprint is not null and m.vector is not null";

    /** 서비스 공용 글(공용 작업 지식, 비서 지시문)은 사용자의 기억 검색에 나오지 않으므로 임베딩하지 않는다. */
    String NOT_SERVICE = " and m.scope <> com.bifos.assistant.memory.domain.type.MemoryScope.SERVICE";


    /** 임베딩 대상 항목을 번호 순으로 읽는다. */
    @Query("select m"
        + " from Memory m"
        + " where m.status = com.bifos.assistant.memory.domain.type.MemoryStatus.ACCEPTED"
        + " and m.retrieval = com.bifos.assistant.memory.domain.type.MemoryRetrieval.SEARCH"
        + " and m.entryType <> com.bifos.assistant.memory.domain.type.MemoryEntryType.SOURCE"
        + " and m.supersededByMemoryId is null"
        + NOT_SERVICE
        + MemoryQueries.NOT_TASK_KNOWLEDGE
        + " order by m.id")
    List<Memory> findEmbeddableMemories();


    /** 임베딩 대상 항목의 푼 글을 번호 순으로 낸다. 풀지 못한 줄은 뺀다. 제목과 본문이 암호문이라 엔티티를 읽어 푼다. */
    default List<MemoryEmbeddingSource> findEmbeddableSources() {
        return sourcesOf(findEmbeddableMemories());
    }


    /** 그 번호 가운데 지금도 임베딩 대상인 항목을 번호 순으로 읽는다. 묶음을 보내기 직전과 쓰기 직전에 다시 읽는 데 쓴다. */
    @Query("select m"
        + " from Memory m"
        + " where m.id in :ids"
        + " and m.status = com.bifos.assistant.memory.domain.type.MemoryStatus.ACCEPTED"
        + " and m.retrieval = com.bifos.assistant.memory.domain.type.MemoryRetrieval.SEARCH"
        + " and m.entryType <> com.bifos.assistant.memory.domain.type.MemoryEntryType.SOURCE"
        + " and m.supersededByMemoryId is null"
        + NOT_SERVICE
        + MemoryQueries.NOT_TASK_KNOWLEDGE
        + " order by m.id")
    List<Memory> findEmbeddableMemoriesByIds(@Param("ids") Collection<Long> ids);


    /** 그 번호 가운데 지금도 임베딩 대상인 항목의 푼 글이다. */
    default List<MemoryEmbeddingSource> findEmbeddableSourcesByIds(Collection<Long> ids) {
        return sourcesOf(findEmbeddableMemoriesByIds(ids));
    }


    private static List<MemoryEmbeddingSource> sourcesOf(List<Memory> memories) {
        return memories.stream()
            .filter(Memory::readable)
            .map(memory -> new MemoryEmbeddingSource(
                memory.id(), memory.scope(), memory.stored().ownerId(), memory.title(), memory.content()))
            .toList();
    }


    /** 벡터가 있는 줄의 모델과 지문이다. 번호 순이고 벡터는 읽지 않는다. */
    @Query("select new com.bifos.assistant.memory.domain.MemoryEmbeddingStamp(m.id, m.model, m.fingerprint)"
        + " from MemoryEmbedding m where" + HAS_VECTOR + NOT_SERVICE + " order by m.id")
    List<MemoryEmbeddingStamp> findStamps();


    /** 그 번호 가운데 벡터가 있는 줄이다. */
    @Query("select new com.bifos.assistant.memory.domain.MemoryEmbeddingVector(m.id, m.model, m.fingerprint, m.vector)"
        + " from MemoryEmbedding m where m.id in :ids and" + HAS_VECTOR)
    List<MemoryEmbeddingVector> findVectors(@Param("ids") Collection<Long> ids);


    /**
     * 한 항목의 벡터를 넣거나 바꾼다. 항목 줄의 다른 칸과 {@code updated_at} 은 바꾸지 않는다.
     *
     * @return 바꾼 줄 수. 그 사이 항목이 지워졌으면 0
     */
    @Modifying
    @Query("update MemoryEmbedding m set m.model = :model, m.fingerprint = :fingerprint, m.vector = :vector where m.id = :memoryId")
    int writeVector(
        @Param("memoryId") Long memoryId,
        @Param("model") String model,
        @Param("fingerprint") byte[] fingerprint,
        @Param("vector") byte[] vector);


    /** 그 항목들의 세 벡터 칸을 모두 비운다. 한 칸만 남은 줄도 함께 비운다. 비운 줄 수를 돌려준다. */
    @Modifying
    @Query("update MemoryEmbedding m set m.model = null, m.fingerprint = null, m.vector = null where m.id in :ids")
    int clearVectors(@Param("ids") Collection<Long> ids);
}
