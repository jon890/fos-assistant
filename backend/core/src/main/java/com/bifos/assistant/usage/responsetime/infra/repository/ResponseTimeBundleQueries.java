package com.bifos.assistant.usage.responsetime.infra.repository;

import com.bifos.assistant.usage.responsetime.domain.ResponseTimeRecord;
import com.bifos.assistant.usage.responsetime.infra.projection.BundleEndRow;
import com.bifos.assistant.usage.responsetime.infra.projection.BundleMemberRow;
import com.bifos.assistant.usage.responsetime.infra.projection.KindCountRow;
import com.bifos.assistant.usage.responsetime.infra.projection.ToolTimeRow;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 사람이 보낸 turn 의 응답 시간 묶음을 순번 범위로 읽고, 묶음의 왕복 집계를 20번째 실행에 적는 쿼리다(응답 시간 추이 설계 「종류, 결과 전달과 묶음」,
 * 「실패와 일관성」). 순번 색인으로 범위만 읽는다. 단계 범위는 {@code tier} 가 있는 메서드가 단계 순번으로 읽는다.
 */
public interface ResponseTimeBundleQueries extends Repository<ResponseTimeRecord, Long> {

    @Query(
        value = """
                select response_kind as kind, max(response_seq_all) as total from agent_execution
                 where user_id = :userId and response_seq_all is not null group by response_kind
                """,
        nativeQuery = true)
    List<KindCountRow> lastSeqAll(@Param("userId") Long userId);


    @Query(
        value = """
                select response_kind as kind, max(response_seq_tier) as total from agent_execution
                 where user_id = :userId and model_tier = :tier and response_seq_tier is not null group by response_kind
                """,
        nativeQuery = true)
    List<KindCountRow> lastSeqTier(@Param("userId") Long userId, @Param("tier") String tier);


    @Query(
        value = """
                select id as id, response_seq_all as seq, response_started_at as startedAtValue,
                       response_first_display_at as firstDisplayAtValue, response_first_answer_at as firstAnswerAtValue,
                       response_done_at as doneAtValue, response_outcome as outcome, response_prep_json as prepJson,
                       response_time_all_model_calls_json as modelCallsJson
                  from agent_execution
                 where user_id = :userId and response_kind = :kind and response_seq_all between :low and :high
                """,
        nativeQuery = true)
    List<BundleMemberRow> membersAll(@Param("userId") Long userId, @Param("kind") String kind, @Param("low") int low,
        @Param("high") int high);


    @Query(
        value = """
                select id as id, response_seq_tier as seq, response_started_at as startedAtValue,
                       response_first_display_at as firstDisplayAtValue, response_first_answer_at as firstAnswerAtValue,
                       response_done_at as doneAtValue, response_outcome as outcome, response_prep_json as prepJson,
                       response_time_tier_model_calls_json as modelCallsJson
                  from agent_execution
                 where user_id = :userId and response_kind = :kind and model_tier = :tier and response_seq_tier between :low and :high
                """,
        nativeQuery = true)
    List<BundleMemberRow> membersTier(@Param("userId") Long userId, @Param("kind") String kind, @Param("tier") String tier,
        @Param("low") int low, @Param("high") int high);


    /** 실행 하나의 응답 시간 칸이다. 평가 문항의 시간을 읽을 때 쓴다. */
    @Query(
        value = """
                select id as id, response_seq_all as seq, response_started_at as startedAtValue,
                       response_first_display_at as firstDisplayAtValue, response_first_answer_at as firstAnswerAtValue,
                       response_done_at as doneAtValue, response_outcome as outcome, response_prep_json as prepJson,
                       null as modelCallsJson
                  from agent_execution where id = :id and response_scope is not null
                """,
        nativeQuery = true)
    Optional<BundleMemberRow> findMember(@Param("id") Long id);


    /** 실행마다 끝난 도구 호출의 시간 합과 시간을 모르는 호출 수다. Control Plane 이 막은 호출은 뺀다. 도구를 부르지 않은 실행은 줄이 없다. */
    @Query(
        value = """
                select execution_id as executionId, coalesce(sum(duration_ms), 0) as totalMs,
                       sum(case when duration_ms is null then 1 else 0 end) as unknownCalls
                  from execution_event
                 where execution_id in (:ids) and event_type = 'TOOL_COMPLETED'
                   and (error_type is null or error_type <> 'policy_blocked')
                 group by execution_id
                """,
        nativeQuery = true)
    List<ToolTimeRow> toolTimes(@Param("ids") Collection<Long> ids);


    /** 결과를 기다리는 사람이 보낸 turn 의 수다. 끝났고 종류를 정했지만 아직 묶음에 넣지 않았다. */
    @Query(
        value = """
                select response_kind as kind, count(*) as total from agent_execution
                 where user_id = :userId and response_scope = 'CHAT' and response_done_at is null
                   and response_kind is not null and status <> 'RUNNING'
                 group by response_kind
                """,
        nativeQuery = true)
    List<KindCountRow> awaitingAll(@Param("userId") Long userId);


    @Query(
        value = """
                select response_kind as kind, count(*) as total from agent_execution
                 where user_id = :userId and response_scope = 'CHAT' and response_done_at is null
                   and response_kind is not null and status <> 'RUNNING' and model_tier = :tier
                 group by response_kind
                """,
        nativeQuery = true)
    List<KindCountRow> awaitingTier(@Param("userId") Long userId, @Param("tier") String tier);


    /** 마감이 지난 전체 단계 묶음의 20번째 실행 가운데 왕복 집계가 빈 것이다. 최근 하루 안에 끝난 것만 본다. */
    @Query(
        value = """
                select id as id, user_id as userId, response_kind as kind, null as tier, response_seq_all as seq
                  from agent_execution
                 where response_scope = 'CHAT' and response_done_at >= :since and response_done_at <= :cutoff
                   and mod(response_seq_all, 20) = 0 and response_time_all_model_calls_json is null
                 limit :limit
                """,
        nativeQuery = true)
    List<BundleEndRow> dueAll(@Param("since") Instant since, @Param("cutoff") Instant cutoff, @Param("limit") int limit);


    @Query(
        value = """
                select id as id, user_id as userId, response_kind as kind, model_tier as tier, response_seq_tier as seq
                  from agent_execution
                 where response_scope = 'CHAT' and response_done_at >= :since and response_done_at <= :cutoff
                   and mod(response_seq_tier, 20) = 0 and response_time_tier_model_calls_json is null
                 limit :limit
                """,
        nativeQuery = true)
    List<BundleEndRow> dueTier(@Param("since") Instant since, @Param("cutoff") Instant cutoff, @Param("limit") int limit);


    @Modifying
    @Query(
        value = """
                update agent_execution set response_time_all_model_calls_json = :json
                 where id = :id and response_time_all_model_calls_json is null
                """,
        nativeQuery = true)
    int recordAll(@Param("id") Long id, @Param("json") String json);


    @Modifying
    @Query(
        value = """
                update agent_execution set response_time_tier_model_calls_json = :json
                 where id = :id and response_time_tier_model_calls_json is null
                """,
        nativeQuery = true)
    int recordTier(@Param("id") Long id, @Param("json") String json);
}
