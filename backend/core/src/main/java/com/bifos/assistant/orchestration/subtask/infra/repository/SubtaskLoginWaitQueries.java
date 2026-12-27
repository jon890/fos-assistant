package com.bifos.assistant.orchestration.subtask.infra.repository;

import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 로그인 카드를 기다리는 줄의 조회와, 로그인 만료로 끝내고 되살리는 전이 쿼리다.
 *
 * <p>{@link DelegatedSubtaskRepository} 가 이어받아 빈 하나로 쓴다. 조건부 전이와 시각의 규칙도 그 저장소와 같다.
 */
interface SubtaskLoginWaitQueries {
    @Query("""
        select s from DelegatedSubtask s where s.userId = :userId and s.status = PAUSED
        and s.loginWaitHandoffId = :handoffId and s.loginWaitExecutionId = :executionId
        """)
    List<DelegatedSubtask> loginFollowers(@Param("userId") Long userId, @Param("handoffId") UUID handoffId,
        @Param("executionId") Long executionId);


    /** 다른 실행이 띄운 그 로그인 카드를 기다리다 만료로 끝난 줄이다. */
    @Query("""
        select s from DelegatedSubtask s where s.userId = :userId and s.status = LOGIN_EXPIRED
        and s.loginWaitHandoffId = :handoffId and s.loginWaitExecutionId = :executionId
        """)
    List<DelegatedSubtask> loginExpiredFollowers(@Param("userId") Long userId, @Param("handoffId") UUID handoffId,
        @Param("executionId") Long executionId);


    /** 관측한 멈춤 시도가 아직 로그인만 기다리면 만료로 끝낸다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'LOGIN_EXPIRED', s.loginExpiredSubtaskId = s.id,
                s.updatedAt = :now, s.endedAt = :now
            where s.id = :id and s.userId = :userId and s.currentExecutionId = :executionId and s.status = 'PAUSED' and s.updatedAt = :observedAt
            """)
    int expireLoginWait(@Param("id") Long id, @Param("userId") Long userId, @Param("executionId") Long executionId, @Param("observedAt") Instant observedAt, @Param("now") Instant now);


    /** 로그인 만료 결과가 필요한 대기 줄만 못 함으로 끝내고 원인 줄을 남긴다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'SKIPPED', s.loginExpiredSubtaskId = :expiredSubtaskId,
                s.updatedAt = :now, s.endedAt = :now
            where s.id = :id and s.status = 'WAITING' and s.updatedAt = :observedAt
            """)
    int skipForLoginExpiry(@Param("id") Long id, @Param("observedAt") Instant observedAt,
        @Param("expiredSubtaskId") Long expiredSubtaskId, @Param("now") Instant now);


    /**
     * 로그인 만료로 끝난 줄을 앞에 다시 줄 세운다. 세션과 보고, 구매를 맡긴 범위, 기다리던 로그인 카드 번호는 둔다. 카드 번호는 이어 가는 글을 찾는 데 쓰고 새 실행이
     * 붙을 때 비운다. 일을 그만뒀으면 바꾸지 않는다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'WAITING', s.resumedAt = :now, s.updatedAt = :now, s.endedAt = null,
                s.loginExpiredSubtaskId = null
            where s.id = :id and s.userId = :userId and s.status = 'LOGIN_EXPIRED' and s.workStoppedAt is null
            """)
    int reopenLoginExpired(@Param("id") Long id, @Param("userId") Long userId, @Param("now") Instant now);


    /** 그 줄의 로그인 만료 때문에 못 함으로 끝난 뒤 줄만 다시 기다리게 한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'WAITING', s.updatedAt = :now, s.endedAt = null, s.loginExpiredSubtaskId = null
            where s.workId = :workId and s.status = 'SKIPPED' and s.loginExpiredSubtaskId = :expiredSubtaskId
            """)
    int restoreSkippedByLoginExpiry(@Param("workId") Long workId, @Param("expiredSubtaskId") Long expiredSubtaskId, @Param("now") Instant now);


    /** 같은 사이트의 새 로그인 카드가 현재 기다림을 이어 받을 때만 참조를 옮긴다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.loginWaitHandoffId = :nextHandoffId, s.loginWaitExecutionId = :nextExecutionId
            where s.id = :id and s.userId = :userId and s.status = 'PAUSED' and s.currentExecutionId = :expectedExecutionId
              and s.updatedAt = :observedAt
              and (s.loginWaitHandoffId is null or s.loginWaitHandoffId = :previousHandoffId)
            """)
    int moveLoginWait(@Param("id") Long id, @Param("userId") Long userId, @Param("expectedExecutionId") Long expectedExecutionId,
        @Param("observedAt") Instant observedAt, @Param("previousHandoffId") UUID previousHandoffId, @Param("nextHandoffId") UUID nextHandoffId,
        @Param("nextExecutionId") Long nextExecutionId);
}
