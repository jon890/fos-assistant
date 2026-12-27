package com.bifos.assistant.quality.taskoutcome.infra.repository;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 구매 일 판정이 실행 기록을 읽고 판정을 적는 쿼리다(docs/features/memory/task-knowledge/design.md 의 「구매 일 판정(PR1)」).
 *
 * <p>판정 칸({@code task_outcome}, {@code task_ended_at})은 엔티티에 읽기 전용으로 매핑하고, 쓰기는 이 저장소의 조건부 UPDATE 로만 한다.
 */
public interface TaskOutcomeRepository extends Repository<AgentExecution, Long> {

    /** 실행 줄을 번호로 읽는다. 루트를 찾을 때 쓴다. */
    @Query("select e from AgentExecution e where e.id in :ids")
    List<AgentExecution> findByIds(@Param("ids") Collection<Long> ids);


    /** 하위 작업을 맡긴 실행이다. 사람이 / 로 맡긴 일은 null 이다. */
    @Query(value = "select s.origin_execution_id from delegated_subtask s where s.id = :subtaskId", nativeQuery = true)
    Long findSubtaskOrigin(@Param("subtaskId") Long subtaskId);


    /** 그 대화의 루트 turn 을 시작 순으로 읽는다. 하위 작업 실행은 turn 이 아니라 뺀다. */
    @Query("""
            select e from AgentExecution e
             where e.conversationId = :conversationId and e.rootExecutionId is null and e.subtaskId is null
             order by e.startedAt, e.id
            """)
    List<AgentExecution> findTurns(@Param("conversationId") Long conversationId);


    /** 그 루트들의 트리에 든 실행 번호다. 루트 자신을 포함한다. */
    @Query("select e.id from AgentExecution e where e.id in :roots or e.rootExecutionId in :roots")
    List<Long> findTreeIds(@Param("roots") Collection<Long> roots);


    /** 그 실행들이 맡긴 하위 작업의 실행 번호다. 하위 작업 자신과 그 아래 실행이 모두 든다. */
    @Query(value = """
            select e.id from agent_execution e join delegated_subtask s on s.id = e.subtask_id
             where s.origin_execution_id in (:ids)
            """, nativeQuery = true)
    List<Long> findSubtaskExecutionIds(@Param("ids") Collection<Long> ids);


    /** 실행 줄의 입력과 출력 토큰 합이다. 사용량 합계와 같이 모르는 토큰은 0 으로 센다. */
    @Query("select coalesce(sum(coalesce(e.inputTokens, 0) + coalesce(e.outputTokens, 0)), 0) from AgentExecution e where e.id in :ids")
    long sumTokens(@Param("ids") Collection<Long> ids);


    /** 그 실행들이 낳은 native 자식의 원장 토큰 합이다. 사용량을 적은({@code DONE}) 줄만 센다. */
    @Query(value = """
            select coalesce(sum(coalesce(j.input_tokens, 0) + coalesce(j.cache_read_tokens, 0) + coalesce(j.cache_write_tokens, 0)
                + coalesce(j.output_tokens, 0)), 0)
              from subagent_usage_job j
             where j.status = 'DONE' and j.execution_id in (:ids)
            """, nativeQuery = true)
    long sumChildTokens(@Param("ids") Collection<Long> ids);


    /** 그 실행들에서 그 도구가 실패한 완료 사건 수다. Control Plane 이 막은 호출은 도구 실패가 아니라 뺀다. */
    @Query(value = """
            select count(*) from execution_event v
             where v.execution_id in (:ids) and v.event_type = 'TOOL_COMPLETED' and v.failed = true
               and (v.tool_name in (:tools) or v.called_tool_name in (:tools))
               and (v.error_type is null or v.error_type <> 'policy_blocked')
            """, nativeQuery = true)
    long countFailedTools(@Param("ids") Collection<Long> ids, @Param("tools") Collection<String> tools);


    /** 평가 전용 사용자인가. */
    @Query(value = "select count(*) from app_user u where u.id = :userId and u.evaluation = true", nativeQuery = true)
    long countEvaluationUser(@Param("userId") Long userId);


    /** 그 가운데 이미 판정을 적은 실행 번호다. */
    @Query(value = "select e.id from agent_execution e where e.id in (:ids) and e.task_outcome is not null", nativeQuery = true)
    List<Long> findJudgedIds(@Param("ids") Collection<Long> ids);


    /** 판정 칸이 비어 있을 때만 적는다. 두 번 돌아도 한 번만 쓰인다. */
    @Modifying
    @Query(value = """
            update agent_execution set task_outcome = :outcome, task_ended_at = :endedAt
             where id = :id and task_outcome is null
            """, nativeQuery = true)
    int writeOutcome(@Param("id") Long id, @Param("outcome") String outcome, @Param("endedAt") Instant endedAt);


    /** 그 시각 뒤에 끝난 일의 판정 글이다. */
    @Query(value = """
            select e.task_outcome from agent_execution e
             where e.task_ended_at >= :from and e.task_outcome is not null
             order by e.task_ended_at
            """, nativeQuery = true)
    List<String> findOutcomesEndedSince(@Param("from") Instant from);
}
