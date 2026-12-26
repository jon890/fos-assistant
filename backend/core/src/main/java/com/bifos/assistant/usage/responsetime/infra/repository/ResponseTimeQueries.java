package com.bifos.assistant.usage.responsetime.infra.repository;

import com.bifos.assistant.shared.util.SqlInstants;
import com.bifos.assistant.usage.responsetime.domain.ResponseTimeRecord;
import com.bifos.assistant.usage.responsetime.infra.projection.DeliveryRow;
import com.bifos.assistant.usage.responsetime.infra.projection.ResultRow;
import com.bifos.assistant.usage.responsetime.infra.projection.SettleRow;
import com.bifos.assistant.usage.responsetime.infra.projection.ToolUseRow;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 응답 시간을 묶음에 넣을 때 읽는 사실과 그 확정을 적는 쿼리다(응답 시간 추이 설계 「종류, 결과 전달과 묶음」).
 *
 * <p>맡긴 결과는 결과 쪽 표({@code agent_execution}, {@code hermes_session_binding}, {@code delegated_subtask}, {@code result_delivery})를 이름으로
 * 읽는다. {@code usage} 는 그 표를 가진 기능보다 아래 층이라 그 저장소를 부르지 않는다. 트랜잭션은 부르는 쪽이 연다.
 */
public interface ResponseTimeQueries extends Repository<ResponseTimeRecord, Long> {

    @Query(
        value = """
                select user_id as userId, conversation_id as conversationId, status as status, finished_at as finishedAtValue,
                       model_tier as modelTier, response_scope as scope, response_answered_at as answeredAtValue,
                       response_kind as kind, response_done_at as doneAtValue
                  from agent_execution where id = :id
                """,
        nativeQuery = true)
    Optional<SettleRow> findSettleRow(@Param("id") Long id);


    /** 그 실행이 다른 에이전트, 하위 작업, Hermes 하위 에이전트에 맡긴 수다. 판단 실행(에이전트 없음, 로그인 판단)은 세지 않는다. */
    @Query(
        value = """
                select (select count(*) from agent_execution c
                         where c.parent_execution_id = :id and c.delegation_key is not null
                           and c.agent_id is not null and c.login_judge = false)
                     + (select count(*) from delegated_subtask s where s.origin_execution_id = :id)
                     + (select count(*) from hermes_session_binding b where b.origin_execution_id = :id)
                """,
        nativeQuery = true)
    long countDelegations(@Param("id") Long id);


    @Query(
        value = """
                select event_type as eventType, tool_name as toolName, called_tool_name as calledToolName,
                       error_type as errorType, tool_call_id as toolCallId
                  from execution_event
                 where execution_id = :id and event_type in ('TOOL_STARTED', 'TOOL_COMPLETED')
                """,
        nativeQuery = true)
    List<ToolUseRow> findToolUses(@Param("id") Long id);


    /** 루트가 바로 맡긴 실행이다. 하위 작업의 실행은 일 단위로 따로 읽는다. 손자 위임은 루트가 맡긴 것이 아니다. */
    @Query(
        value = """
                select c.id as resultId,
                       case when c.status = 'CANCELLED' then c.finished_at end as closedAtValue,
                       c.result_delivered_at as markedAtValue,
                       case when c.result_received_by_execution_id = :id then 1 else 0 end as receivedByRoot,
                       case when c.result_received_by_execution_id is not null
                             and c.result_received_by_execution_id <> :id then 1 else 0 end as receivedByOther
                  from agent_execution c
                 where c.parent_execution_id = :id and c.delegation_key is not null
                   and c.agent_id is not null and c.login_judge = false and c.subtask_id is null
                """,
        nativeQuery = true)
    List<ResultRow> findDelegatedResults(@Param("id") Long id);


    /** 루트에서 시작해 끝 소식으로 대화를 깨울 Hermes 하위 에이전트다. */
    @Query(
        value = """
                select b.id as resultId, null as closedAtValue, b.result_delivered_at as markedAtValue,
                       0 as receivedByRoot, 0 as receivedByOther
                  from hermes_session_binding b
                 where b.origin_execution_id = :id and b.wake_eligible = true
                """,
        nativeQuery = true)
    List<ResultRow> findNativeResults(@Param("id") Long id);


    /** 루트가 만든 일이다. 하위 작업 실행이 루트 turn 이 끝난 뒤 생겨도 일 단위로 센다. */
    @Query(
        value = """
                select s.work_id as resultId,
                       max(s.work_stopped_at) as closedAtValue,
                       min(e.result_delivered_at) as markedAtValue,
                       max(case when e.result_received_by_execution_id = :id then 1 else 0 end) as receivedByRoot,
                       max(case when e.result_received_by_execution_id is not null
                                 and e.result_received_by_execution_id <> :id then 1 else 0 end) as receivedByOther
                  from delegated_subtask s left join agent_execution e on e.subtask_id = s.id
                 where s.origin_execution_id = :id
                 group by s.work_id
                """,
        nativeQuery = true)
    List<ResultRow> findWorkResults(@Param("id") Long id);


    @Query(
        value = """
                select items_json as itemsJson, last_attempt_status as lastAttemptStatus,
                       last_attempt_finished_at as lastAttemptFinishedAtValue
                  from result_delivery where conversation_id = :conversationId
                """,
        nativeQuery = true)
    List<DeliveryRow> findDeliveries(@Param("conversationId") Long conversationId);


    /** 대화를 지운 시각이다. 지우지 않았거나 대화가 없으면 비어 있다. 시각 값은 {@link SqlInstants#of} 로 읽는다. */
    @Query(value = "select deleted_at from conversation where id = :conversationId", nativeQuery = true)
    List<Object> findConversationDeletedAt(@Param("conversationId") Long conversationId);


    @Query(
        value = "select coalesce(max(response_seq_all), 0) from agent_execution where user_id = :userId and response_kind = :kind",
        nativeQuery = true)
    int maxSeqAll(@Param("userId") Long userId, @Param("kind") String kind);


    @Query(
        value = """
                select coalesce(max(response_seq_tier), 0) from agent_execution
                 where user_id = :userId and response_kind = :kind and model_tier = :tier
                """,
        nativeQuery = true)
    int maxSeqTier(@Param("userId") Long userId, @Param("kind") String kind, @Param("tier") String tier);


    /** 끝났을 때 한 번 정한 종류를 적는다. 결과를 기다리는 동안에도 남는다. */
    @Modifying
    @Query(value = "update agent_execution set response_kind = :kind where id = :id and response_kind is null", nativeQuery = true)
    int recordKind(@Param("id") Long id, @Param("kind") String kind);


    /** 묶음에 넣는다. 순번은 사람이 보낸 turn 만 받고 평가는 비워 둔다. 이미 넣었으면 0 이다. */
    @Modifying
    @Query(
        value = """
                update agent_execution
                   set response_outcome = :outcome, response_done_at = :doneAt,
                       response_seq_all = :seqAll, response_seq_tier = :seqTier
                 where id = :id and response_done_at is null
                """,
        nativeQuery = true)
    int settle(
        @Param("id") Long id,
        @Param("outcome") String outcome,
        @Param("doneAt") Instant doneAt,
        @Param("seqAll") Integer seqAll,
        @Param("seqTier") Integer seqTier);


    /** 측정했지만 아직 묶음에 넣지 않은 끝난 실행이다. 번호 순으로 {@code afterId} 뒤부터 돌아가며 본다. */
    @Query(
        value = """
                select id from agent_execution
                 where response_scope is not null and response_done_at is null and status <> 'RUNNING' and id > :afterId
                 order by id limit :limit
                """,
        nativeQuery = true)
    List<Long> findUnsettled(@Param("afterId") long afterId, @Param("limit") int limit);
}
