package com.bifos.assistant.memory.infra;

import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.MemoryCollectionCount;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.context.annotation.Primary;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 기억 엔티티의 기본 저장소다. 작업 지식의 전용 저장소도 같은 엔티티를 사용한다. */
@Primary
public interface MemoryRepository extends JpaRepository<Memory, Long>, JpaSpecificationExecutor<Memory>, MemoryEmbeddingRepository {

    Optional<Memory> findByProposalDedupKey(String proposalDedupKey);


    /** 엔티티를 먼저 읽지 않고 중복 후보의 번호만 찾는다. 쓰기 전에 잠가 다시 읽는다. */
    @Query("select m.id from Memory m where m.proposalDedupKey = :proposalDedupKey")
    Optional<Long> findIdByProposalDedupKey(@Param("proposalDedupKey") String proposalDedupKey);


    /** 엔티티를 먼저 읽지 않고 그 주인, collection, key 의 개인 문서 번호만 찾는다. 쓰기 전에 잠가 다시 읽는다(rule-68). */
    @Query("select m.id from Memory m where m.scope = com.bifos.assistant.memory.domain.type.MemoryScope.USER"
        + " and m.ownerUserId = :ownerUserId and m.collection = :collection and m.documentKey = :documentKey")
    Optional<Long> findUserDocumentId(
        @Param("ownerUserId") Long ownerUserId, @Param("collection") String collection, @Param("documentKey") String documentKey);


    /** 엔티티를 먼저 읽지 않고 그 주인의 그 key 를 가진 개인 줄 번호를 모든 collection 에서 찾는다. 영역을 넘는 합치기의 key 넘겨받기가 잠가 다시 읽는다(rule-68). */
    @Query("select m.id from Memory m where m.scope = com.bifos.assistant.memory.domain.type.MemoryScope.USER"
        + " and m.ownerUserId = :ownerUserId and m.documentKey = :documentKey order by m.id")
    List<Long> findUserDocumentIdsByKey(@Param("ownerUserId") Long ownerUserId, @Param("documentKey") String documentKey);


    /** 그 주인의 그 key 를 가진 줄이다. key 는 collection 마다 유일하므로 여럿일 수 있다. {@code [[key]]} 풀이가 쓴다. */
    List<Memory> findByScopeAndOwnerUserIdAndDocumentKeyOrderByIdAsc(MemoryScope scope, Long ownerUserId, String documentKey);


    /**
     * 그 주인의 그 key 를 가진 줄 가운데 그 collection 밖의 것이다. 영역을 넘는 key 검사가 쓴다. 같은 collection 의 줄은 뒤에서 잠가 읽으므로 잠그지 않고 먼저 올리지
     * 않는다(rule-68).
     */
    List<Memory> findByScopeAndOwnerUserIdAndDocumentKeyAndCollectionNotOrderByIdAsc(
        MemoryScope scope, Long ownerUserId, String documentKey, String collection);


    List<Memory> findByScopeAndOwnerUserIdAndEntryTypeOrderByCollectionAscDocumentKeyAsc(
        MemoryScope scope, Long ownerUserId, MemoryEntryType entryType);


    List<Memory> findByScopeAndOwnerUserIdAndStatusOrderByIdAsc(
        MemoryScope scope, Long ownerUserId, MemoryStatus status);


    Optional<Memory> findByScopeAndOwnerUserIdAndCollectionAndDocumentKey(
        MemoryScope scope, Long ownerUserId, String collection, String documentKey);


    /** 데이터 key 로 옮기지 않은 줄의 번호를 찾는다. 잠그지 않고 읽으므로 쓰기 전에 잠가 다시 읽는다(ADR-20261103 / memory-encryption). */
    @Query("select m.id from Memory m where m.dataKeyId is null and m.scope <> com.bifos.assistant.memory.domain.type.MemoryScope.SERVICE order by m.id")
    List<Long> findIdsWithoutDataKey();


    /** 요약 칸이 아직 이관 전({@code NULL})인 줄의 번호다. 기동 요약 이관({@code MemorySummaryBackfill})이 쓴다. */
    @Query("select m.id from Memory m where m.storedSummary is null" + MemoryQueries.NOT_TASK_KNOWLEDGE + " order by m.id")
    List<Long> findIdsWithPendingSummary();


    /** 요약 칸이 이관 전이고 이미 데이터 key 의 암호문인 줄의 번호다. 암호화가 켜진 설치의 요약 이관이 쓴다. */
    @Query("select m.id from Memory m where m.storedSummary is null and m.dataKeyId is not null"
        + MemoryQueries.NOT_TASK_KNOWLEDGE + " order by m.id")
    List<Long> findSealedIdsWithPendingSummary();


    /** 제안 중복 키가 있는 줄의 번호다. 기동할 때 그 키를 주인 key 의 HMAC 으로 바꾸는 데 쓴다(ADR-20261103 / memory-sensitivity-removal). */
    @Query("select m.id from Memory m where m.proposalDedupKey is not null and m.scope <> com.bifos.assistant.memory.domain.type.MemoryScope.SERVICE order by m.id")
    List<Long> findIdsWithProposalDedupKey();


    /**
     * 항목 한 줄을 쓰기 잠금으로 읽는다.
     *
     * <p>고치거나 지울 때 그 전의 값을 판으로 남기는데, 두 요청이 같은 판 번호를 읽으면 같은 판을 두 번 남기려 한다.
     * 한 번에 하나씩 돌려 둘째가 첫째가 올린 판 번호를 읽게 한다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Memory m where m.id = :id")
    Optional<Memory> findByIdForUpdate(@Param("id") Long id);


    /**
     * 한 사용자와 그 그룹의 실릴 수 있는 항목을 collection 마다 센다.
     *
     * <p>실릴 수 있는 항목은 {@code ACCEPTED} 이고 {@code SOURCE} 도 {@code ARCHIVE} 도 아니며 대체되지 않은({@code superseded_by_memory_id} 가 빈) 줄이다. collection 은
     * 거르지 않는다. 범위는 그 사용자의 {@code USER} 항목과 그 그룹의 {@code GROUP} 항목이다.
     *
     * @param userId 항목 주인이다. null 이면 {@code USER} 조건이 참이 되지 않아 그룹 항목만 센다
     * @param groupId 셀 그룹이다
     */
    @Query("select new com.bifos.assistant.memory.domain.MemoryCollectionCount(m.collection, count(m))"
        + " from Memory m"
        + " where m.status = com.bifos.assistant.memory.domain.type.MemoryStatus.ACCEPTED"
        + " and m.entryType <> com.bifos.assistant.memory.domain.type.MemoryEntryType.SOURCE"
        + " and m.retrieval <> com.bifos.assistant.memory.domain.type.MemoryRetrieval.ARCHIVE"
        + " and m.supersededByMemoryId is null"
        + " and ((m.scope = com.bifos.assistant.memory.domain.type.MemoryScope.USER and m.ownerUserId = :userId)"
        + " or (m.scope = com.bifos.assistant.memory.domain.type.MemoryScope.GROUP and m.groupId = :groupId))"
        + MemoryQueries.NOT_TASK_KNOWLEDGE + " group by m.collection")
    List<MemoryCollectionCount> countLoadableByCollection(@Param("userId") Long userId, @Param("groupId") Long groupId);


    /** 출처별 지우기를 되돌린 줄에 제안 중복 키를 다시 적는다. 엔티티를 거치지 않으므로 영속 문맥을 비운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "update memory set proposal_dedup_key = :dedupKey where id = :id and proposal_dedup_key is null", nativeQuery = true)
    int restoreProposalDedupKey(@Param("id") Long id, @Param("dedupKey") String dedupKey);


    /** 그 사용자의 개인 줄이 있는 collection 이다. 하루 정리가 정리할 collection 을 고른다. */
    @Query("select distinct m.collection from Memory m where m.ownerUserId = :userId"
        + " and m.scope = com.bifos.assistant.memory.domain.type.MemoryScope.USER")
    List<String> findPersonalCollections(@Param("userId") Long userId);


    /** 그 사용자의 그 collection 개인 줄 번호다. 하루 정리의 코드 단계와 남은 제안 처리가 훑는다. */
    @Query("select m.id from Memory m where m.ownerUserId = :userId and m.collection = :collection"
        + " and m.scope = com.bifos.assistant.memory.domain.type.MemoryScope.USER order by m.id")
    List<Long> findPersonalIdsIn(@Param("userId") Long userId, @Param("collection") String collection);


    /** 그 사용자의 그 collection 에 남은 개인 제안 번호다. 엔티티를 읽지 않으므로 지우는 쪽이 잠근 뒤 상태를 다시 본다. */
    @Query("select m.id from Memory m where m.ownerUserId = :userId and m.collection = :collection"
        + " and m.scope = com.bifos.assistant.memory.domain.type.MemoryScope.USER"
        + " and m.status = com.bifos.assistant.memory.domain.type.MemoryStatus.PROPOSED order by m.id")
    List<Long> findPersonalProposalIdsIn(@Param("userId") Long userId, @Param("collection") String collection);


    /** 그 사용자의 그 collection 에 그 시각까지 생긴 남은 개인 제안 번호다. 하루 정리의 마무리가 그 실행이 본 제안만 지운다. */
    @Query("select m.id from Memory m where m.ownerUserId = :userId and m.collection = :collection"
        + " and m.scope = com.bifos.assistant.memory.domain.type.MemoryScope.USER"
        + " and m.status = com.bifos.assistant.memory.domain.type.MemoryStatus.PROPOSED and m.createdAt <= :before order by m.id")
    List<Long> findPersonalProposalIdsInBefore(
        @Param("userId") Long userId, @Param("collection") String collection, @Param("before") Instant before);


    /** 그 사용자의 그 collection 에서 그 시각 뒤에 바뀐 받아들인 개인 줄이 있는가. 습관 문서는 뺀다. 하루 정리가 그날 다시 볼지 정한다. */
    @Query("select count(m) > 0 from Memory m where m.ownerUserId = :userId and m.collection = :collection"
        + " and m.scope = com.bifos.assistant.memory.domain.type.MemoryScope.USER"
        + " and m.status = com.bifos.assistant.memory.domain.type.MemoryStatus.ACCEPTED and m.updatedAt > :since"
        + MemoryQueries.NOT_NEXT_STEP_HABIT)
    boolean existsChangedSince(@Param("userId") Long userId, @Param("collection") String collection, @Param("since") Instant since);


    /** 그 사용자의 개인 기억 번호다. 사용자 정리가 딸린 줄을 지우는 데 쓴다(ADR-20261101 / user-purge). */
    @Query("select m.id from Memory m where m.ownerUserId = :userId and m.scope = :scope")
    List<Long> findIdsByOwnerAndScope(@Param("userId") Long userId, @Param("scope") MemoryScope scope);


    /** 그 항목을 대신한 것으로 적힌 옛 항목의 번호다. 대화의 기억 지우기가 옛 대체 줄을 함께 지우기 대기로 바꿀 때 쓴다. */
    @Query(value = "select id from memory where superseded_by_memory_id = :newerId order by id", nativeQuery = true)
    List<Long> findIdsSupersededByMemory(@Param("newerId") Long newerId);


    /** 지우기 대기로 {@code before} 이전에 바뀐 줄의 번호다. 시간 정리가 확정한다. */
    @Query("select m.id from Memory m where m.status = com.bifos.assistant.memory.domain.type.MemoryStatus.FORGOTTEN and m.updatedAt <= :before")
    List<Long> findForgottenIdsBefore(@Param("before") Instant before);


    /** 그 사용자들이 주인인 지우기 대기 줄의 번호다. 관리자 확정이 쓴다. */
    @Query("select m.id from Memory m where m.status = com.bifos.assistant.memory.domain.type.MemoryStatus.FORGOTTEN and m.ownerUserId in :userIds")
    List<Long> findForgottenIdsOf(@Param("userIds") Collection<Long> userIds);


    /** 사용자 정리 때 그 번호의 기억 항목을 지운다. 지운 행 수를 돌려준다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from Memory m where m.id in :ids")
    int deleteAllByIds(@Param("ids") Collection<Long> ids);


    /**
     * 그 항목을 대신한 것으로 적힌 옛 항목의 칸을 비운다. 이 기능 전에 대체 칸으로 합친 기록을 되돌릴 때 옛 항목이 다시 실리게 한다. 칸은 엔티티가
     * 쓰지 않아 native 쿼리로 바꾼다.
     *
     * @return 비운 줄 수
     */
    @Modifying(flushAutomatically = true)
    @Query(value = "update memory set superseded_by_memory_id = null where superseded_by_memory_id = :newerId", nativeQuery = true)
    int clearSupersededBy(@Param("newerId") Long newerId);


    /** key 가 빈 문서에 key 를 준다. 합치기를 되돌릴 때 옛 문서에 key 를 돌려준다. */
    @Modifying(flushAutomatically = true)
    @Query(value = "update memory set document_key = :documentKey where id = :id and document_key is null", nativeQuery = true)
    int assignDocumentKey(@Param("id") Long id, @Param("documentKey") String documentKey);


    /** 그 새 문서가 대신한 옛 문서에 key 를 돌려준다. */
    @Modifying(flushAutomatically = true)
    @Query(value = "update memory set document_key = :documentKey"
        + " where superseded_by_memory_id = :newerId and entry_type = 'DOCUMENT' and document_key is null", nativeQuery = true)
    int restoreDocumentKey(@Param("newerId") Long newerId, @Param("documentKey") String documentKey);
}
