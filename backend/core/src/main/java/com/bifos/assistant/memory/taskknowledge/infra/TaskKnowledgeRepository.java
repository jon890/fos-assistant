package com.bifos.assistant.memory.taskknowledge.infra;

import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.entity.Memory;
import java.time.LocalDate;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

public interface TaskKnowledgeRepository extends Repository<Memory, Long> {
    String PERSONAL = "m.collection = '" + MemoryCollection.TASK_KNOWLEDGE + "'"
        + " and m.scope = com.bifos.assistant.memory.domain.type.MemoryScope.USER"
        + " and m.ownerUserId = :userId"
        + " and m.entryType = com.bifos.assistant.memory.domain.type.MemoryEntryType.DOCUMENT"
        + " and m.status = com.bifos.assistant.memory.domain.type.MemoryStatus.ACCEPTED"
        + " and m.supersededByMemoryId is null";

    String PUBLIC_FILE = "m.collection = '" + MemoryCollection.TASK_KNOWLEDGE + "'"
        + " and m.scope = com.bifos.assistant.memory.domain.type.MemoryScope.SERVICE"
        + " and m.entryType = com.bifos.assistant.memory.domain.type.MemoryEntryType.DOCUMENT"
        + " and m.status = com.bifos.assistant.memory.domain.type.MemoryStatus.ACCEPTED"
        + " and m.documentKey is not null and m.taskProposal is null and m.supersededByMemoryId is null";

    String PROPOSAL = "m.collection = '" + MemoryCollection.TASK_KNOWLEDGE + "'"
        + " and m.scope = com.bifos.assistant.memory.domain.type.MemoryScope.SERVICE"
        + " and m.documentKey is null and m.taskProposal is not null";

    String USAGE = "update Memory m set m.lastUsedOn = case when :followed = true then :today else m.lastUsedOn end,"
        + " m.failureCount = case when :followed = true then 0 else m.failureCount + 1 end where ";
    String SAME_REVISION = " and m.id = :id and m.revision = :revision";


    @Query("select m from Memory m where " + PUBLIC_FILE + " order by m.documentKey")
    List<Memory> publicFiles();


    @Query("select m from Memory m where " + PUBLIC_FILE + " and m.id = :id")
    Optional<Memory> publicFile(@Param("id") Long id);


    @Query("select m from Memory m where " + PUBLIC_FILE + " and m.documentKey in :keys")
    List<Memory> publicFilesWithKeys(@Param("keys") List<String> keys);


    @Query("select distinct m.acceptedAt from Memory m where " + PUBLIC_FILE
        + " and m.id in :ids and m.acceptedByUserId is not null and m.acceptedAt >= :since")
    List<Instant> publicFilesCreatedSince(@Param("ids") List<Long> ids, @Param("since") Instant since);


    /** 그 파일들을 받아들이거나 배포가 넣은 시각이다. 받아들인 사람이 없는 줄도 센다. */
    @Query("select distinct m.acceptedAt from Memory m where " + PUBLIC_FILE + " and m.id in :ids and m.acceptedAt >= :since")
    List<Instant> publicFilesAddedSince(@Param("ids") List<Long> ids, @Param("since") Instant since);


    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Memory m where " + PUBLIC_FILE + " and m.documentKey = :key")
    Optional<Memory> lockPublicFile(@Param("key") String key);


    @Query("select m from Memory m where " + PROPOSAL + " and m.status = com.bifos.assistant.memory.domain.type.MemoryStatus.PROPOSED")
    List<Memory> openProposals();


    /** 열린 제안의 번호와 대상만 읽는다. 뒤이어 잠근 줄이 옛 상태로 보이지 않게 줄 자체는 읽지 않는다. */
    @Query("select m.id as id, m.taskProposal as taskProposal from Memory m where " + PROPOSAL
        + " and m.status = com.bifos.assistant.memory.domain.type.MemoryStatus.PROPOSED order by m.id")
    List<OpenProposal> openProposalTargets();


    @Query("select m.id from Memory m where " + PROPOSAL + " and m.proposalDedupKey = :key")
    Optional<Long> proposalId(@Param("key") String key);


    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Memory m where " + PROPOSAL + " and m.id = :id")
    Optional<Memory> lockProposal(@Param("id") Long id);


    @Query("select m from Memory m where " + PROPOSAL + " and m.id in :ids")
    List<Memory> proposals(@Param("ids") Collection<Long> ids);


    @Modifying
    @Query("update Memory m set m.lastUsedOn = :today where " + PROPOSAL + SAME_REVISION
        + " and m.status = com.bifos.assistant.memory.domain.type.MemoryStatus.PROPOSED")
    int recordProposal(@Param("id") Long id, @Param("revision") int revision, @Param("today") LocalDate today);


    @Modifying
    @Query(USAGE + PUBLIC_FILE + SAME_REVISION)
    int recordPublic(@Param("id") Long id, @Param("revision") int revision, @Param("followed") boolean followed, @Param("today") LocalDate today);


    @Query("select m from Memory m where " + PERSONAL + " order by m.documentKey")
    List<Memory> owned(@Param("userId") Long userId);


    /** 그 번호 가운데 살아 있는 overlay 다. 주제 요령의 key 에는 {@code --} 가 없다. */
    @Query("select m.id from Memory m where " + PERSONAL + " and m.id in :ids and m.documentKey like '%--%'")
    List<Long> overlayIds(@Param("userId") Long userId, @Param("ids") Collection<Long> ids);


    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Memory m where " + PERSONAL + " and m.id = :id")
    Optional<Memory> lockPersonal(@Param("userId") Long userId, @Param("id") Long id);


    // 호출자가 먼저 파일이나 개인 요령을 잠그고 권한과 버전을 확인한다.
    @Modifying
    @Query("update Memory m set m.taskCleanupReviewedOn = :today, m.failureCount = 0"
        + " where m.id = :id and m.revision = :revision")
    int keep(@Param("id") Long id, @Param("revision") int revision, @Param("today") LocalDate today);


    /** 남은 겹침 표시를 지운다. 호출자가 먼저 그 파일을 잠근다. 관리자 저장과 되돌리기, 제안 반영, 그대로 두기가 같은 트랜잭션에서 부른다. */
    @Modifying
    @Query("update Memory m set m.taskCommonOverlap = null where m.id = :id and m.taskCommonOverlap is not null")
    int clearCommonOverlap(@Param("id") Long id);


    @Modifying
    @Query("update Memory m set m.failureCount = 0 where m.id = :id and m.revision = :revision")
    int clearFailures(@Param("id") Long id, @Param("revision") int revision);


    /** 같은 버전을 읽은 결과만 기록한다. 본문, 수정 시각, 버전 이력은 그대로다. */
    @Modifying
    @Query(USAGE + PERSONAL + SAME_REVISION
        + " and m.retrieval <> com.bifos.assistant.memory.domain.type.MemoryRetrieval.ARCHIVE")
    int record(@Param("userId") Long userId, @Param("id") Long id, @Param("revision") int revision,
        @Param("followed") boolean followed, @Param("today") LocalDate today);
}
