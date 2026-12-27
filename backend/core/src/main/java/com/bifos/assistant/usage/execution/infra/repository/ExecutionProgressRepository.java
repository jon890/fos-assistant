package com.bifos.assistant.usage.execution.infra.repository;

import com.bifos.assistant.usage.execution.infra.projection.SubtaskStepCountRow;
import com.bifos.assistant.usage.execution.infra.projection.ExecutionLastToolRow;
import com.bifos.assistant.usage.execution.infra.projection.ExecutionProgressRow;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 실행 줄의 {@code progress_line} 과 {@code progress_key_id} 만 다루는 저장소다(docs/features/chat/mobile-default-chat/design.md 의
 * 「갱신 문구(PR3)」).
 *
 * <p>엔티티는 두 칸을 {@code insertable = false, updatable = false} 로만 매핑한다. 스트림 스레드와 실행을 끝내는 쪽이 같은 줄을
 * 엔티티로 저장하므로, 쓸 수 있게 두면 옛 값이 새 안내를 덮는다(rule-68). 그래서 아래 쿼리로만 읽고 쓴다.
 */
public interface ExecutionProgressRepository extends Repository<AgentExecution, Long> {

    /**
     * 도는 실행의 마지막 중간 안내를 적는다. 끝난 실행에는 적지 않고 0 을 돌려준다. 대화를 지우는 정리는 도는 실행이 끝나기를 기다리므로
     * 지운 뒤에 다시 적히지 않는다.
     *
     * <p>트랜잭션은 {@code ExecutionProgress} 가 연다.
     */
    @Modifying
    @Query(
        value = """
                update agent_execution set progress_line = :line, progress_key_id = :keyId
                 where id = :id and status = 'RUNNING'
                """,
        nativeQuery = true)
    int record(@Param("id") Long id, @Param("line") String line, @Param("keyId") Long keyId);


    /** 그 번호들 가운데 중간 안내가 적힌 실행의 안내다. 암호문이면 그대로 낸다. */
    @Query(
        value = """
                select id as executionId, progress_line as line, progress_key_id as keyId from agent_execution
                 where id in (:ids) and progress_line is not null
                """,
        nativeQuery = true)
    List<ExecutionProgressRow> findLines(@Param("ids") Collection<Long> ids);


    /** 그 번호들의 실행마다 마지막으로 시작한 도구의 이름이다. 다리 도구 줄은 plugin 기록이 본 실제 이름이 있으면 그 이름이다. 도구를 부르지 않은 실행은 빠진다. */
    @Query(
        value = """
                select e.execution_id as executionId, coalesce(e.called_tool_name, e.tool_name) as toolName from execution_event e
                 where e.execution_id in (:ids) and e.event_type = 'TOOL_STARTED'
                   and e.sequence = (select max(x.sequence) from execution_event x
                                      where x.execution_id = e.execution_id and x.event_type = 'TOOL_STARTED')
                """,
        nativeQuery = true)
    List<ExecutionLastToolRow> findLastTools(@Param("ids") Collection<Long> ids);


    /** 하위 작업마다 그 실행들의 {@code TOOL_COMPLETED} 사건 수와 마지막 사건 시각이다. 사건이 없는 하위 작업은 빠진다. */
    @Query(
        value = """
                select a.subtask_id as subtaskId, count(*) as steps, max(e.occurred_at) as lastAtValue from execution_event e
                  join agent_execution a on a.id = e.execution_id
                 where a.subtask_id in (:ids) and e.event_type = 'TOOL_COMPLETED'
                 group by a.subtask_id
                """,
        nativeQuery = true)
    List<SubtaskStepCountRow> countCompletedTools(@Param("ids") Collection<Long> subtaskIds);


    /**
     * 맡긴 실행의 작업 이름을 비어 있을 때만 한 번 적는다. 같은 호출이 다시 와도 앞의 이름을 덮지 않는다.
     * 트랜잭션은 {@code ExecutionProgress} 가 연다.
     */
    @Modifying
    @Query(
        value = """
                update agent_execution set task_title = :title, task_title_key_id = :keyId
                 where id = :id and task_title is null
                """,
        nativeQuery = true)
    int recordTitle(@Param("id") Long id, @Param("title") String title, @Param("keyId") Long keyId);


    /** 그 번호들 가운데 작업 이름이 적힌 실행의 이름이다. 암호문이면 그대로 낸다. */
    @Query(
        value = """
                select id as executionId, task_title as line, task_title_key_id as keyId from agent_execution
                 where id in (:ids) and task_title is not null
                """,
        nativeQuery = true)
    List<ExecutionProgressRow> findTitles(@Param("ids") Collection<Long> ids);


    /** 그 대화 실행의 중간 안내와 작업 이름을 비운다. 트랜잭션은 {@code ConversationExecutionPurge} 가 연다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
        value = """
                update agent_execution set progress_line = null, progress_key_id = null, task_title = null, task_title_key_id = null
                 where conversation_id = :conversationId and (progress_line is not null or task_title is not null)
                """,
        nativeQuery = true)
    int clearOf(@Param("conversationId") Long conversationId);
}
