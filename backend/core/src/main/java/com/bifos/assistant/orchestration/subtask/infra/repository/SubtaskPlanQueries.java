package com.bifos.assistant.orchestration.subtask.infra.repository;

import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import java.time.Instant;
import java.util.Collection;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 시작하지 않은 계획 줄의 시작, 고치기, 접기와 기한 쿼리다(docs/features/agent/plan-preview/design.md).
 *
 * <p>{@link DelegatedSubtaskRepository} 가 이어받아 빈 하나로 쓴다. 조건부 전이와 시각의 규칙도 그 저장소와 같다.
 */
interface SubtaskPlanQueries {
    /** 현재 버전의 계획을 한 번만 대기 상태로 바꾼다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'WAITING', s.startRequestedAt = :now, s.queuedAt = :now, s.updatedAt = :now
            where s.workId = :workId and s.status = 'PLANNED' and s.plannedAt = :plannedAt and s.plannedAt > :cutoff
            """)
    int startPlan(@Param("workId") Long workId, @Param("plannedAt") Instant plannedAt,
        @Param("cutoff") Instant cutoff, @Param("now") Instant now);


    /** 사람이 시작하는 계획의 모든 줄에 받을 때 정한 계정을 한 번 적는다. 품질 평가의 계획처럼 이미 적힌 줄은 바꾸지 않는다(usage-daily-quota 설계 "저장"). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.quotaScope = :scope, s.modelCategory = :category
            where s.workId = :workId and s.status = 'PLANNED' and s.quotaScope is null
            """)
    int acceptPlan(@Param("workId") Long workId, @Param("scope") QuotaScope scope, @Param("category") String category);


    /** 고친 계획의 시각을 그 일의 모든 줄에 새로 적는다. 시작한 계획은 바꾸지 않는다(설계 「계획 고치기」). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.plannedAt = :now, s.updatedAt = :now
            where s.workId = :workId and s.status = 'PLANNED'
            """)
    int replan(@Param("workId") Long workId, @Param("now") Instant now);


    /** 시작하지 않은 계획을 접는다. 실행이 없어 일의 마무리를 거치지 않고 마무리 시각을 함께 적는다(설계 「접기」). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'UNSTARTED', s.updatedAt = :now, s.endedAt = :now, s.workFinishedAt = :now
            where s.workId = :workId and s.status = 'PLANNED'
            """)
    int foldPlan(@Param("workId") Long workId, @Param("now") Instant now);


    /**
     * 기한이 지난 그 사용자의 계획을 접는다. 마지막으로 만들거나 고친 때가 {@code cutoff} 이전이다. 그 사이 시작한 줄은
     * {@code PLANNED} 가 아니라 바뀌지 않는다(설계 「기한」).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'UNSTARTED', s.updatedAt = :now, s.endedAt = :now, s.workFinishedAt = :now
            where s.userId = :userId and s.status = 'PLANNED' and s.plannedAt <= :cutoff
            """)
    int expirePlans(@Param("userId") Long userId, @Param("cutoff") Instant cutoff, @Param("now") Instant now);


    /**
     * 그 대화에 {@code since} 부터 만들거나 고친, 아직 접히지 않은 계획이 있는가. 기한은 {@link #expirePlans} 와 같은 {@code cutoff} 로 본다. 기본 대화의
     * 날을 미리 넘길지 정할 때 쓴다.
     */
    @Query("""
            select count(s) > 0 from DelegatedSubtask s
            where s.userId = :userId and s.conversationId = :conversationId and s.status = 'PLANNED'
              and s.plannedAt >= :since and s.plannedAt > :cutoff
            """)
    boolean existsOpenPlan(@Param("userId") Long userId, @Param("conversationId") Long conversationId, @Param("since") Instant since,
        @Param("cutoff") Instant cutoff);


    /** 고친 계획에서 남는 단계를 지운다. 실행이 없는 계획 줄만 지운다(설계 DECISION11). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from DelegatedSubtask s where s.id in :ids and s.status = 'PLANNED'")
    int deletePlanned(@Param("ids") Collection<Long> ids);
}
