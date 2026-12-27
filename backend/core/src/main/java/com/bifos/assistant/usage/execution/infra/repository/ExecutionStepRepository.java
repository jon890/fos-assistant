package com.bifos.assistant.usage.execution.infra.repository;

import com.bifos.assistant.usage.execution.infra.projection.SubtaskStepRow;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 사건 줄의 조작 목적({@code purpose_text}, {@code purpose_key_id})을 적고, 하위 작업의 작업 과정을 읽는 저장소다
 * (docs/features/agent/multi-task-card/design.md 의 「작업 과정과 조작 수」).
 *
 * <p>목적의 AAD 에는 사건 줄 번호가 들어 줄을 저장한 뒤에야 쓸 수 있다. 엔티티는 두 칸을 읽기 전용으로만 매핑하고 아래 쿼리로만 쓴다.
 */
public interface ExecutionStepRepository extends Repository<ExecutionEvent, Long> {

    /**
     * 저장한 사건 줄에 조작 목적을 한 번 적는다. 이미 적힌 줄과 지운 대화의 실행 줄에는 적지 않는다. 대화를 지우는 쪽은 지운 시각을 먼저 적고 본문을 비우므로,
     * 비운 뒤에 다시 적히지 않는다.
     *
     * <p>트랜잭션은 {@code ToolPurposes} 가 연다.
     */
    @Modifying
    @Query(
        value = """
                update execution_event set purpose_text = :text, purpose_key_id = :keyId
                 where id = :id and purpose_text is null
                   and not exists (select 1 from agent_execution a join conversation c on c.id = a.conversation_id
                                    where a.id = execution_event.execution_id and c.deleted_at is not null)
                """,
        nativeQuery = true)
    int recordPurpose(@Param("id") Long eventId, @Param("text") String text, @Param("keyId") Long keyId);


    /**
     * 그 하위 작업의 모든 실행(손자 포함)의 도구 완료 줄이다. 일어난 순서다. 카드의 조작 수와 같은 줄을 센다
     * ({@link ExecutionProgressRepository#countCompletedTools}).
     *
     * @param startedTargetTools 검색어나 읽은 주소가 시작 줄에만 있는 도구. 같은 호출의 시작 줄에서 덧붙임을 함께 읽는다
     */
    @Query(
        value = """
                select e.id as eventId, e.execution_id as executionId, a.user_id as userId,
                       coalesce(e.called_tool_name, e.tool_name) as toolName, e.tool_name as recordedToolName, e.detail as detail, e.failed as failed,
                       e.duration_ms as durationMs,
                       case when e.tool_name in (:startedTargetTools) then
                         (select s.detail from execution_event s
                           where s.execution_id = e.execution_id and s.event_type = 'TOOL_STARTED' and s.tool_name = e.tool_name
                             and s.tool_call_id = e.tool_call_id and s.sequence < e.sequence
                           order by s.sequence desc limit 1) end as startedDetail,
                       e.error_type as errorType, e.purpose_text as purpose, e.purpose_key_id as purposeKeyId
                  from execution_event e
                  join agent_execution a on a.id = e.execution_id
                 where a.subtask_id = :subtaskId and e.event_type = 'TOOL_COMPLETED'
                 order by e.occurred_at, e.id
                 limit :limit
                """,
        nativeQuery = true)
    List<SubtaskStepRow> findSteps(@Param("subtaskId") Long subtaskId, @Param("startedTargetTools") Collection<String> startedTargetTools,
        @Param("limit") int limit);


    /** 그 하위 작업의 도구 완료 줄을 가장 늦은 것부터 읽는다. 진행 중 카드의 최근 줄이 쓴다({@link #findSteps} 와 같은 줄이고 순서만 거꾸로다). */
    @Query(
        value = """
                select e.id as eventId, e.execution_id as executionId, a.user_id as userId,
                       coalesce(e.called_tool_name, e.tool_name) as toolName, e.tool_name as recordedToolName, e.detail as detail, e.failed as failed,
                       e.duration_ms as durationMs,
                       case when e.tool_name in (:startedTargetTools) then
                         (select s.detail from execution_event s
                           where s.execution_id = e.execution_id and s.event_type = 'TOOL_STARTED' and s.tool_name = e.tool_name
                             and s.tool_call_id = e.tool_call_id and s.sequence < e.sequence
                           order by s.sequence desc limit 1) end as startedDetail,
                       e.error_type as errorType, e.purpose_text as purpose, e.purpose_key_id as purposeKeyId
                  from execution_event e
                  join agent_execution a on a.id = e.execution_id
                 where a.subtask_id = :subtaskId and e.event_type = 'TOOL_COMPLETED'
                 order by e.occurred_at desc, e.id desc
                 limit :limit
                """,
        nativeQuery = true)
    List<SubtaskStepRow> findLatestSteps(@Param("subtaskId") Long subtaskId, @Param("startedTargetTools") Collection<String> startedTargetTools,
        @Param("limit") int limit);


    /** 그 대화 실행의 사건 줄에서 조작 목적을 비운다. 트랜잭션은 {@code ConversationExecutionPurge} 가 연다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
        value = """
                update execution_event set purpose_text = null, purpose_key_id = null
                 where purpose_text is not null
                   and execution_id in (select a.id from agent_execution a where a.conversation_id = :conversationId)
                """,
        nativeQuery = true)
    int clearPurposesOf(@Param("conversationId") Long conversationId);
}
