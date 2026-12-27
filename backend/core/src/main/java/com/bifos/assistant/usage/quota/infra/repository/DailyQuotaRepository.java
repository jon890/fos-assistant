package com.bifos.assistant.usage.quota.infra.repository;

import com.bifos.assistant.usage.quota.domain.SharedDailyCost;
import com.bifos.assistant.usage.quota.domain.UserDailyLimit;
import com.bifos.assistant.user.domain.AppUser;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 하루 한도와 그날 쓴 금액을 읽고, 한도를 바꾼다. 합계는 저장하지 않고 부를 때마다 실행 줄에서 센다. */
public interface DailyQuotaRepository extends Repository<AppUser, Long> {

    /**
     * {@code [from, to)} 에 시작한 공용 실행의 금액 합과 금액을 모르는 실행 수다. 도는 실행은 금액이 없어 합에 0 으로 들어가고 미확인 수에는 넣지 않는다.
     * Hermes 에 제출하지 못하고 끝난 실행은 쓴 것이 없어 미확인이 아니다. 모델 왕복을 기다리는 실행도 곧 확정되므로 미확인이 아니다.
     */
    @Query("select new com.bifos.assistant.usage.quota.domain.SharedDailyCost("
        + "e.userId,"
        + " coalesce(sum(e.estimatedCostMicros), 0L),"
        + " sum(case when e.estimatedCostMicros is null and e.hermesRunId is not null"
        + " and e.status <> com.bifos.assistant.usage.execution.domain.type.ExecutionStatus.RUNNING"
        + " and (e.costBasis is null or e.costBasis <> com.bifos.assistant.usage.execution.domain.type.CostBasis.AWAITING_CALLS)"
        + " then 1L else 0L end))"
        + " from AgentExecution e"
        + " where e.userId in :userIds and e.startedAt >= :from and e.startedAt < :to"
        + " and e.quotaScope = com.bifos.assistant.usage.execution.domain.type.QuotaScope.SHARED"
        + " group by e.userId")
    List<SharedDailyCost> sumSharedExecutions(
        @Param("userIds") Collection<Long> userIds, @Param("from") Instant from, @Param("to") Instant to);


    /**
     * 같은 실행을 부모로 둔 하위 에이전트의 금액 합과, 확인에 실패했거나 가격이 없는 하위 에이전트 수다. 사용량을 늦게 읽어도 부모가 시작한 날에 든다. 아직
     * 읽는 중({@code WAITING})인 줄은 미확인으로 세지 않는다.
     */
    @Query("select new com.bifos.assistant.usage.quota.domain.SharedDailyCost("
        + "e.userId,"
        + " coalesce(sum(j.estimatedCostMicros), 0L),"
        + " sum(case when j.estimatedCostMicros is null and j.status <> 'WAITING' then 1L else 0L end))"
        + " from SubagentUsageJob j, AgentExecution e"
        + " where e.id = j.executionId"
        + " and e.userId in :userIds and e.startedAt >= :from and e.startedAt < :to"
        + " and e.quotaScope = com.bifos.assistant.usage.execution.domain.type.QuotaScope.SHARED"
        + " group by e.userId")
    List<SharedDailyCost> sumSharedSubagents(
        @Param("userIds") Collection<Long> userIds, @Param("from") Instant from, @Param("to") Instant to);


    @Query("select new com.bifos.assistant.usage.quota.domain.UserDailyLimit(u.id, u.dailyQuotaMicros) from AppUser u where u.id in :userIds")
    List<UserDailyLimit> findLimits(@Param("userIds") Collection<Long> userIds);


    /** 한도를 바꾼다. null 이면 서버 설정의 기본값으로 되돌린다. 엔티티 저장이 이 칸을 덮지 않으므로 이 쿼리로만 바꾼다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update AppUser u set u.dailyQuotaMicros = :limitMicros, u.updatedAt = :at where u.id = :userId")
    int changeLimit(@Param("userId") Long userId, @Param("limitMicros") Long limitMicros, @Param("at") Instant at);
}
