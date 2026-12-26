package com.bifos.assistant.connector.action.infra.repository;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import java.time.Instant;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 예약 작업 하나에 준 24시간 쓰기 허용을 승인 줄의 허락 칸으로 주고 읽고 거둔다(scheduled-write-permission 설계의 "허용의 저장").
 *
 * <p>유효한 허용은 범위가 {@code SCHEDULED_TASK} 이고 거두지 않았고 기간이 남은 줄이다. 도구를 가리지 않으므로 조건에 플러그인과 도구 이름을 두지
 * 않는다. 주기와 거두기는 허락 칸만 바꾸는 갱신으로 한다.
 */
public interface ScheduledWriteGrantRepository extends Repository<ConnectorAction, Long> {

    /** 그 사용자의 그 예약 작업에 지금 통하는 24시간 허용이 있는가. */
    @Query("""
            select count(a) > 0 from ConnectorAction a
            where a.grant.scope = SCHEDULED_TASK
              and a.userId = :userId and a.scheduledTaskId = :taskId
              and a.grant.revokedAt is null and a.grant.expiresAt > :now
            """)
    boolean existsActive(@Param("userId") Long userId, @Param("taskId") Long taskId, @Param("now") Instant now);


    /**
     * 그 사용자의 답을 기다리는 예약 작업 승인 줄에 허용을 적는다. 남의 줄, 예약 작업의 것이 아닌 줄, 이미 답한 줄, 허락이 있는 줄은 바꾸지 않는다.
     *
     * @return 허용을 적었으면 1
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ConnectorAction a set a.grant.scope = SCHEDULED_TASK, a.grant.expiresAt = :expiresAt
            where a.id = :actionId and a.userId = :userId and a.scheduledTaskId is not null
              and a.status = PENDING and a.expiresAt > :now and a.grant.scope is null
            """)
    int grant(
        @Param("actionId") Long actionId, @Param("userId") Long userId, @Param("expiresAt") Instant expiresAt, @Param("now") Instant now);


    /** 그 사용자의 허용 하나를 거둔다. 이미 거둔 줄은 처음 거둔 시각을 그대로 둔다. 거둔 수를 돌려준다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ConnectorAction a set a.grant.revokedAt = :now
            where a.id = :actionId and a.userId = :userId
              and a.grant.scope = SCHEDULED_TASK and a.grant.revokedAt is null
            """)
    int revoke(@Param("actionId") Long actionId, @Param("userId") Long userId, @Param("now") Instant now);


    /**
     * 그 사용자의 24시간 허용을 플러그인과 상관없이 모두 거둔다. 거둔 수를 돌려준다. 연결을 바꾸는 트랜잭션이 읽어 둔 엔티티를 이어 쓰므로 비우지 않는다.
     */
    @Modifying(flushAutomatically = true)
    @Query("""
            update ConnectorAction a set a.grant.revokedAt = :now
            where a.userId = :userId and a.grant.scope = SCHEDULED_TASK and a.grant.revokedAt is null
            """)
    int revokeAllOfUser(@Param("userId") Long userId, @Param("now") Instant now);
}
