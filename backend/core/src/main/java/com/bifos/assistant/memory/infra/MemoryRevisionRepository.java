package com.bifos.assistant.memory.infra;

import com.bifos.assistant.memory.domain.entity.MemoryRevision;
import com.bifos.assistant.memory.domain.entity.MemoryRevisionId;
import com.bifos.assistant.memory.domain.type.MemoryChangeType;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MemoryRevisionRepository extends JpaRepository<MemoryRevision, MemoryRevisionId> {

    /** 한 항목의 물러난 판을 오래된 것부터 낸다. 지운 항목의 번호로도 찾는다. */
    List<MemoryRevision> findByIdMemoryIdOrderByIdRevisionAsc(Long memoryId);


    /** 그 사용자의 버전 기록 가운데 그 까닭으로 시작하고 그 시각부터 남은 것의 수다. 하루 정리의 그날 알림이 코드 단계의 바뀜을 센다. */
    long countByOwnerUserIdAndReasonStartingWithAndChangedAtGreaterThanEqual(Long ownerUserId, String reason, Instant since);


    /** 그 사용자의 그 종류 버전 가운데 까닭이 그 글로 끝나고 그 시각 뒤에 남은 첫 번째 것이다. 합쳐 지운 옛 key 가 어느 문서로 이어졌는지 지문으로 찾는다. */
    Optional<MemoryRevision> findFirstByOwnerUserIdAndChangeTypeAndReasonEndingWithAndChangedAtAfterOrderByChangedAtAscIdMemoryIdAsc(
        Long ownerUserId, MemoryChangeType changeType, String reason, Instant after);


    /**
     * 데이터 key 로 옮기지 않은 revision 의 번호다(ADR-20261103 / memory-encryption).
     *
     * <p>지운 값을 확정해 제목과 본문을 비운 줄({@code erasedAt} 이 있고 본문이 빈 값)은 옮길 글이 없어 뺀다. 빼지 않으면 이관이 빈 글을 암호화하고,
     * 지우기 정리가 그 암호문을 다시 비우며 {@code dataKeyId} 를 null 로 돌려 기동마다 같은 줄을 되풀이해 쓴다.
     */
    @Query("select r.id from MemoryRevision r where r.dataKeyId is null and r.scope <> com.bifos.assistant.memory.domain.type.MemoryScope.SERVICE"
        + " and not (r.erasedAt is not null and r.storedContent = '') order by r.id.memoryId, r.id.revision")
    List<MemoryRevisionId> findIdsWithoutDataKey();


    /** 공용 파일을 다른 원문으로 교체한 시각이다. 초기화 때는 이전 원문이 없다. */
    @Query("select r.changedAt from MemoryRevision r where r.id.memoryId in :ids and r.changedAt >= :since"
        + " and r.scope = com.bifos.assistant.memory.domain.type.MemoryScope.SERVICE"
        + " and r.changeType = com.bifos.assistant.memory.domain.type.MemoryChangeType.UPDATED order by r.changedAt")
    List<Instant> serviceChangesSince(@Param("ids") List<Long> ids, @Param("since") Instant since);


    /** revision 한 줄을 쓰기 잠금으로 읽는다. 기동할 때의 이관이 저장 모양을 바꾸기 전에 쓴다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from MemoryRevision r where r.id = :id")
    Optional<MemoryRevision> findByIdForUpdate(@Param("id") MemoryRevisionId id);


    /** 그 기억의 아직 지우지 않은 모든 버전에 지운 때를 적는다. 어느 버전에 지운 값이 있었는지 코드가 알 수 없어 모두 가린다(설계 DECISION7). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update MemoryRevision r set r.erasedAt = :at where r.id.memoryId = :memoryId and r.erasedAt is null")
    int markErased(@Param("memoryId") Long memoryId, @Param("at") Instant at);


    /** 되돌린 지우기의 표시만 비운다. 앞서 확정한 지우기의 표시는 남는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update MemoryRevision r set r.erasedAt = null where r.id.memoryId = :memoryId and r.erasedAt = :at")
    int unmarkErased(@Param("memoryId") Long memoryId, @Param("at") Instant at);


    /** 지운 때가 적힌 그 기억의 버전에서 제목과 본문, 요약을 지운다. 다시 불러도 결과가 같다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        update MemoryRevision r set r.storedTitle = '', r.storedContent = '', r.storedSummary = null, r.dataKeyId = null
        where r.id.memoryId = :memoryId and r.erasedAt is not null and r.storedContent <> ''""")
    int blankErased(@Param("memoryId") Long memoryId);


    /** 지운 때가 {@code until} 이전인 그 기억의 버전에서만 값을 지운다. 같은 기억의 더 뒤 지우기는 되돌릴 수 있게 남긴다. 다시 불러도 결과가 같다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        update MemoryRevision r set r.storedTitle = '', r.storedContent = '', r.storedSummary = null, r.dataKeyId = null
        where r.id.memoryId = :memoryId and r.erasedAt is not null and r.erasedAt <= :until and r.storedContent <> ''""")
    int blankErasedUntil(@Param("memoryId") Long memoryId, @Param("until") Instant until);


    /** 그 기억에 그 시각으로 지운 때가 적힌 버전이 있는가. 한 지우기가 함께 대기로 둔 옛 대체 줄을 찾는다. */
    boolean existsByIdMemoryIdAndErasedAt(Long memoryId, Instant erasedAt);


    /** 통째로 지운 기억의 모든 버전에서 주제 이름(document_key)을 지운다. 지식 문서의 key 도 지운 값이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update MemoryRevision r set r.documentKey = null where r.id.memoryId = :memoryId and r.documentKey is not null")
    int clearDocumentKeys(@Param("memoryId") Long memoryId);


    /** 지운 때가 {@code before} 이전인데 값이 아직 남은 버전의 기억 번호다. 시간 정리가 확정한다. */
    @Query("select distinct r.id.memoryId from MemoryRevision r where r.erasedAt <= :before and r.storedContent <> ''")
    List<Long> findErasedPendingMemoryIds(@Param("before") Instant before);


    /** 그 사용자들이 주인인 버전 가운데 지운 값이 아직 남은 것의 기억 번호다. 관리자 확정이 쓴다. */
    @Query("select distinct r.id.memoryId from MemoryRevision r where r.ownerUserId in :userIds and r.erasedAt is not null and r.storedContent <> ''")
    List<Long> findErasedPendingMemoryIdsOf(@Param("userIds") Collection<Long> userIds);


    /** 사용자 정리 때 그 사용자가 주인이던 변경 이력을 모두 지운다. 그룹 기억의 이력은 주인이 비어 있어 남는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from MemoryRevision r where r.ownerUserId = :userId")
    int deleteAllOfOwner(@Param("userId") Long userId);
}
