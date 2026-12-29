package com.bifos.assistant.memory.infra.repository;

import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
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

public interface MemoryCaptureRepository extends JpaRepository<MemoryCapture, Long> {

    /** 한 대화에서 그 사용자가 남긴 기록을 만든 순으로 낸다. 되돌린 기록은 뺀다. */
    List<MemoryCapture> findByUserIdAndConversationIdAndUndoneAtIsNullOrderByIdAsc(Long userId, Long conversationId);


    /** 한 대화에서 그 사용자가 남긴 그 종류의 되돌리지 않은 기록 가운데 {@code after} 뒤의 것이다. 메시지 뒤 확정이 쓴다. */
    List<MemoryCapture> findByUserIdAndConversationIdAndKindInAndUndoneAtIsNullAndCreatedAtAfter(
        Long userId, Long conversationId, Collection<MemoryCaptureKind> kinds, Instant after);


    /** 그 종류의 되돌리지 않은 기록 가운데 {@code after} 뒤의 것이다. 시간 정리가 메시지 뒤의 지우기를 찾는다. */
    List<MemoryCapture> findByKindInAndUndoneAtIsNullAndCreatedAtAfter(Collection<MemoryCaptureKind> kinds, Instant after);


    /** 되돌리기가 같은 기록을 두 번 처리하지 않게 잠가 읽는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from MemoryCapture c where c.id = :id")
    Optional<MemoryCapture> findByIdForUpdate(@Param("id") Long id);


    /** 사용자가 아직 되돌리지 않은 생성 기록에서 요령을 처음 남긴 대화를 읽는다. */
    List<MemoryCapture> findByMemoryIdInAndUserIdAndKindAndUndoneAtIsNull(
        Collection<Long> ids, Long userId, MemoryCaptureKind kind);


    /** 그 항목을 남긴 마지막 기록 가운데 그 종류의 것이다. 제안을 받아들일 때 그 제안의 합치기 번호를 읽는다. */
    Optional<MemoryCapture> findFirstByMemoryIdAndKindOrderByIdDesc(Long memoryId, MemoryCaptureKind kind);


    /** 그 항목에 그 사용자가 남긴 마지막 기록 가운데 그 종류들의 것이다. 되돌린 기록도 낸다. 되돌리기 도구가 쓴다. */
    Optional<MemoryCapture> findFirstByMemoryIdAndUserIdAndKindInOrderByIdDesc(Long memoryId, Long userId, Collection<MemoryCaptureKind> kinds);


    /** 그 실행들이 남긴 기록이다. 하루 정리의 하루 상한을 센다. */
    List<MemoryCapture> findByExecutionIdIn(Collection<Long> executionIds);


    /** 그 기억의 되돌리지 않은 그 종류 기록이다. 대화의 지우기 대기와 출처별 지우기의 대기를 나눈다. */
    List<MemoryCapture> findByMemoryIdAndKindAndUndoneAtIsNull(Long memoryId, MemoryCaptureKind kind);


    /** 그 실행들이 그 사용자의 그 collection 에 남긴 그 종류의 기록 수다. 처음 채우기가 만든 지식 제안을 센다. */
    @Query("""
        select count(c) from MemoryCapture c, Memory m
        where m.id = c.memoryId and c.userId = :userId and c.executionId in :executionIds and c.kind = :kind and m.collection = :collection""")
    long countByExecutionsAndCollection(
        @Param("userId") Long userId,
        @Param("executionIds") Collection<Long> executionIds,
        @Param("kind") MemoryCaptureKind kind,
        @Param("collection") String collection);


    /** 고치기 전 버전의 값을 지운 기록에서 "바뀐 점 한 줄" 을 비운다. 설명에도 지운 사실이 들 수 있다. 다시 불러도 결과가 같다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        update MemoryCapture c set c.storedChangeNote = null
        where c.memoryId = :memoryId and c.storedChangeNote is not null and exists (
            select 1 from MemoryRevision r
            where r.id.memoryId = c.memoryId and r.id.revision = c.baseRevision and r.erasedAt is not null and r.storedContent = '')""")
    int clearBlankedChangeNotes(@Param("memoryId") Long memoryId);


    /** 사용자 정리 때 그 사용자의 기록에서 "바뀐 점 한 줄" 을 모두 비운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update MemoryCapture c set c.storedChangeNote = null where c.userId = :userId and c.storedChangeNote is not null")
    int clearChangeNotesOfUser(@Param("userId") Long userId);
}
