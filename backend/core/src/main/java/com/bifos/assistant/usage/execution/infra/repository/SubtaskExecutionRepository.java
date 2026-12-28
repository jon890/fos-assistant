package com.bifos.assistant.usage.execution.infra.repository;

import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 실행 줄의 {@code subtask_id} 를 적고 읽는다(docs/features/agent/multi-task-card/design.md 의 「하위 작업 줄」).
 *
 * <p>{@code subtask_id} 는 엔티티에 매핑하지 않는다. 실행 줄은 끝날 때 엔티티로 다시 저장되는데, 매핑하면 그 저장이 옛 값을 덮을 수 있다.
 * 시작할 때 한 번 적고 바꾸지 않는다. {@link AgentExecutionRepository} 가 파일 길이 상한에 닿아 따로 둔다.
 */
public interface SubtaskExecutionRepository extends Repository<AgentExecution, Long> {

    /** 그 실행이 속한 하위 작업이다. 없거나 하위 작업 밖이면 null 이다. */
    @Query(value = "select subtask_id from agent_execution where id = :id", nativeQuery = true)
    Long findSubtaskId(@Param("id") Long executionId);


    /** 그 하위 작업에서 돈 모든 실행의 번호다. 멈췄다 이어진 실행과 그 아래 다른 에이전트에게 맡긴 실행도 들어간다. */
    @Query(value = "select id from agent_execution where subtask_id = :subtaskId", nativeQuery = true)
    List<Long> findIdsOf(@Param("subtaskId") Long subtaskId);


    /** 실행 줄에 하위 작업을 적는다. 이미 적혔으면 바꾸지 않는다. 부르는 쪽의 트랜잭션 안에서 돈다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "update agent_execution set subtask_id = :subtaskId where id = :id and subtask_id is null", nativeQuery = true)
    int assign(@Param("id") Long executionId, @Param("subtaskId") Long subtaskId);


    /** 일로 올린 실행과 그 자손 가운데 번호가 없는 줄에만 적는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "update agent_execution set subtask_id = :subtaskId where id in (:ids) and subtask_id is null", nativeQuery = true)
    int assignAll(@Param("ids") Collection<Long> executionIds, @Param("subtaskId") Long subtaskId);


    /** 그 하위 작업에 딸린 {@code RUNNING} 실행 줄 수다. 하위 작업 자신과 그 아래 실행을 함께 센다. */
    @Query(value = "select count(*) from agent_execution where subtask_id = :subtaskId and status = 'RUNNING'", nativeQuery = true)
    long countRunning(@Param("subtaskId") Long subtaskId);


    /** 그 하위 작업 안에서 다시 맡긴 {@code RUNNING} 위임 수다. 루트당 위임 한도를 하위 작업 안에서 센다. */
    @Query(value = """
            select count(*) from agent_execution e join agent_execution p on p.id = e.parent_execution_id
            where e.subtask_id = :subtaskId and e.status = 'RUNNING' and e.delegation_key is not null
              and p.subtask_id = :subtaskId
            """, nativeQuery = true)
    long countRunningDelegationsInside(@Param("subtaskId") Long subtaskId);


    /** 그 루트 아래 하위 작업 밖의 {@code RUNNING} 위임 수다. 루트당 위임 한도는 하위 작업 쪽 실행을 세지 않는다. */
    @Query(value = """
            select count(*) from agent_execution
            where root_execution_id = :rootId and status = 'RUNNING' and delegation_key is not null
              and subtask_id is null
            """, nativeQuery = true)
    long countRunningDelegationsOutsideSubtasks(@Param("rootId") Long rootExecutionId);


    /**
     * 그 하위 작업 자신의 실행(부모가 하위 작업 밖) 가운데 마지막으로 성공한 것이다. 다시 실행의 기준이다. Hermes 가 바빠 실패한 시도는 맡은 에이전트가 보지
     * 못했으므로 기준이 아니다. 없으면 null 이다.
     */
    @Query(value = """
            select e.* from agent_execution e join delegated_subtask s on s.id = e.subtask_id
            left join agent_execution p on p.id = e.parent_execution_id
            where e.subtask_id = :subtaskId and e.status = 'SUCCEEDED'
              and (p.subtask_id is null or p.subtask_id <> :subtaskId)
              and (e.parent_execution_id is not null or s.origin_execution_id is not null or s.question_message_id is not null
                   or e.hermes_session_id = s.correlation_session_id)
            order by e.id desc limit 1
            """, nativeQuery = true)
    AgentExecution findLastSucceededOwn(@Param("subtaskId") Long subtaskId);


    /**
     * 그 하위 작업 자신의 실행 가운데 마지막으로 성공하거나 실패한 것이다. 다시 하는 시도와 결과 답에 줄 실패 까닭의 기준이다. Hermes 가 바빠 실패한 시도는
     * 맡은 에이전트가 보지 못했으므로 뺀다. 없으면 null 이다.
     */
    @Query(value = """
            select e.* from agent_execution e join delegated_subtask s on s.id = e.subtask_id
            left join agent_execution p on p.id = e.parent_execution_id
            where e.subtask_id = :subtaskId and e.status in ('SUCCEEDED', 'FAILED')
              and (e.error_code is null or e.error_code <> 'HERMES_BUSY')
              and (p.subtask_id is null or p.subtask_id <> :subtaskId)
              and (e.parent_execution_id is not null or s.origin_execution_id is not null or s.question_message_id is not null
                   or e.hermes_session_id = s.correlation_session_id)
            order by e.id desc limit 1
            """, nativeQuery = true)
    AgentExecution findLastEndedOwn(@Param("subtaskId") Long subtaskId);


    /**
     * 그 하위 작업이 마지막으로 줄 선 뒤에 모델을 정하고 시작한 그 하위 작업 자신의 마지막 실행이다. 재개와 자동 재시도가 이 실행의 AI 계정을 따른다. 다시 맡긴 실행과 모델을 정하지
     * 못한 시도는 뺀다. 고쳐 다시 시킨 줄은 앞 실행을 따르지 않는다. 없으면 null 이다.
     */
    @Query("""
        select max(e.id) from AgentExecution e join DelegatedSubtask s on s.id = e.subtaskId
        left join AgentExecution p on p.id = e.parentExecutionId
        where e.subtaskId = :subtaskId and e.startedAt >= s.queuedAt
          and (e.quotaScope in (QuotaScope.SHARED, QuotaScope.PERSONAL) or e.provider is not null or e.modelTier is not null)
          and (p.subtaskId is null or p.subtaskId <> :subtaskId)
          and (e.parentExecutionId is not null or s.originExecutionId is not null or s.questionMessageId is not null
               or e.hermesSessionId = s.correlationSessionId)
        """)
    Long findLastOwnSinceQueued(@Param("subtaskId") Long subtaskId);


    /**
     * 그 하위 작업에서 그 session 으로 {@code since} 이후에 시작한 실행 수다. Hermes 가 바빴거나 제출 전에 멈췄거나 브라우저 차례를 기다리는 시도는
     * 세지 않는다. 손자 질문을 이미 이어 갔는지 본다(docs/features/agent/delegated-ask/design.md 의 「손자의 질문」).
     */
    @Query(value = """
            select count(*) from agent_execution
            where subtask_id = :subtaskId and hermes_session_id = :sessionId and started_at >= :since
              and browser_wait_at is null
              and (status <> 'FAILED' or error_code is null or error_code <> 'HERMES_BUSY')
              and (status <> 'CANCELLED' or submitted_at is not null)
            """, nativeQuery = true)
    long countStartedInSessionSince(@Param("subtaskId") Long subtaskId, @Param("sessionId") String sessionId, @Param("since") Instant since);


    /** 그 하위 작업 자신의 실행 가운데 {@code since} 뒤에 시작해 성공으로 끝난 수다. 브라우저 차례에 막혀 화면을 만지지 못한 실행은 세지 않는다. */
    @Query("""
        select count(e) from AgentExecution e join DelegatedSubtask s on s.id = e.subtaskId
        left join AgentExecution p on p.id = e.parentExecutionId
        where e.subtaskId = :subtaskId and e.status = ExecutionStatus.SUCCEEDED and e.startedAt > :since and e.ask.browserWaitAt is null
          and (p.subtaskId is null or p.subtaskId <> :subtaskId)
          and (e.parentExecutionId is not null or s.originExecutionId is not null or s.questionMessageId is not null
               or e.hermesSessionId = s.correlationSessionId)
        """)
    long countSucceededOwnSince(@Param("subtaskId") Long subtaskId, @Param("since") Instant since);


    /** 하위 작업 밖에서 그 대화의 마지막 답을 사용자가 멈췄는가. */
    @Query("""
        select count(e) > 0 from AgentExecution e
        where e.status = ExecutionStatus.CANCELLED and e.id = (select max(last.id) from AgentExecution last
          where last.conversationId = :conversationId and last.parentExecutionId is null and last.subtaskId is null)
        """)
    boolean lastAnswerStopped(@Param("conversationId") Long conversationId);


    /** 그 실행이 브라우저 차례에 막힌 채 끝났으면 1 이다. */
    @Query(value = "select count(*) from agent_execution where id = :id and browser_wait_at is not null", nativeQuery = true)
    long countBrowserWait(@Param("id") Long executionId);


    /** 브라우저 차례에 막힌 채 끝난 실행을 하위 작업의 상태를 옮기는 트랜잭션에서 기록한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            update agent_execution set browser_wait_at = :now
            where id = :id and status = 'SUCCEEDED' and browser_wait_at is null
            """, nativeQuery = true)
    void markBrowserWait(@Param("id") Long executionId, @Param("now") Instant now);


    /**
     * 그 하위 작업에서 {@code since} 뒤에 시작해 끝난 손자 이어 가기 실행이다. 부모가 같은 하위 작업 안이고, 같은 session 의 앞 실행이 질문을 올려 이 실행이
     * 시작하기 전에 답을 받았다. 성공과 Hermes 바쁨이 아닌 실패만 넣고, 다시 물었거나 브라우저 차례를 기다린 실행은 뺀다. 하위 작업 자신의 다음 시도에 그
     * 결과를 넘긴다.
     */
    @Query(value = """
            select e.* from agent_execution e join delegated_subtask s on s.id = e.subtask_id
            left join agent_execution p on p.id = e.parent_execution_id
            where e.subtask_id = :subtaskId and e.started_at >= :since
              and (p.subtask_id = :subtaskId or
                   e.parent_execution_id is null and s.origin_execution_id is null and s.question_message_id is null
                   and e.hermes_session_id <> s.correlation_session_id)
              and e.asked_at is null and e.browser_wait_at is null
              and (e.status = 'SUCCEEDED' or e.status = 'FAILED' and (e.error_code is null or e.error_code <> 'HERMES_BUSY'))
              and exists (select 1 from agent_execution a
                          where a.subtask_id = :subtaskId and a.id < e.id and a.hermes_session_id = e.hermes_session_id
                            and a.ask_answered_at is not null and a.ask_answered_at <= e.started_at)
            order by e.id
            """, nativeQuery = true)
    List<AgentExecution> findGrandchildResumesSince(@Param("subtaskId") Long subtaskId, @Param("since") Instant since);


    /** 그 하위 작업 안에서 다시 맡겨 성공한 실행이다. 앞 결과를 넘길 때 늦게 끝난 것을 고른다. */
    @Query(value = """
            select e.* from agent_execution e join agent_execution p on p.id = e.parent_execution_id
            where e.subtask_id = :subtaskId and e.status = 'SUCCEEDED' and p.subtask_id = :subtaskId
            order by e.id
            """, nativeQuery = true)
    List<AgentExecution> findSucceededInside(@Param("subtaskId") Long subtaskId);


    /**
     * 그 일의 하위 작업 실행 줄(하위 작업 자신과 그 아래) 가운데 전했다는 표시가 빈 줄에 시각을 적는다. 일의 결과 답을 전하거나, 결과 답이 없는 일을 정리할 때
     * 부른다. 부르는 쪽의 트랜잭션 안에서 돈다.
     *
     * @return 바꾼 줄 수. 0 이면 다른 쪽이 먼저 전했다
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            update agent_execution set result_delivered_at = :now
            where result_delivered_at is null
              and subtask_id in (select x.id from delegated_subtask x where x.work_id = :workId)
            """, nativeQuery = true)
    int markWorkDelivered(@Param("workId") Long workId, @Param("now") Instant now);


    /** 그 일의 하위 작업 실행 줄 가운데 받은 실행이 빈 줄에 {@code receiverId} 를 적는다. 하위 작업 안에서 다시 맡긴 줄은 먼저 받은 실행을 지킨다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            update agent_execution set result_received_by_execution_id = :receiverId
            where result_received_by_execution_id is null and id <> :receiverId
              and subtask_id in (select x.id from delegated_subtask x where x.work_id = :workId)
            """, nativeQuery = true)
    int recordWorkReceiver(@Param("workId") Long workId, @Param("receiverId") Long receiverId);


    /** 그 일의 하위 작업 실행 줄 가운데 {@code receiverId} 가 받아 간 줄 수다. */
    @Query(value = "select count(*) from agent_execution where result_received_by_execution_id = :receiverId"
        + " and subtask_id in (select x.id from delegated_subtask x where x.work_id = :workId)", nativeQuery = true)
    int countWorkReceivedBy(@Param("workId") Long workId, @Param("receiverId") Long receiverId);


    /** 그 일의 모든 하위 작업 실행이다. 다시 한 시도와 하위 작업 안에서 맡긴 실행을 함께 준다. */
    @Query(value = """
            select e.id from agent_execution e join delegated_subtask s on s.id = e.subtask_id
            where s.work_id = :workId
            order by e.id
            """, nativeQuery = true)
    List<Long> findWorkRunIds(@Param("workId") Long workId);


    /**
     * {@code receiverId} 가 결과를 바로 받아 간 일들의 모든 하위 작업 실행이다. 받은 실행 칸에는 색인이 없어 받은 실행의 대화 안에서만 찾는다.
     */
    @Query(value = """
            select e.id from agent_execution e join delegated_subtask s on s.id = e.subtask_id
            where s.work_id in (
                select x.work_id from agent_execution r join delegated_subtask x on x.id = r.subtask_id
                where r.conversation_id = (select a.conversation_id from agent_execution a where a.id = :receiverId)
                  and r.result_received_by_execution_id = :receiverId)
            order by e.id
            """, nativeQuery = true)
    List<Long> findReceivedWorkRunIds(@Param("receiverId") Long receiverId);


    /** 그 시각에 돌던 하위 작업 자신의 실행이 성공으로 끝났는가. 그 시각 앞에 마지막으로 시작한 그 session 의 실행을 본다. */
    @Query(value = """
            select count(*) from agent_execution e
            where e.status = 'SUCCEEDED' and e.id = (select max(o.id) from agent_execution o
                where o.subtask_id = :subtaskId and o.hermes_session_id = :sessionId and o.started_at <= :at)
            """, nativeQuery = true)
    long countSucceededOwnAt(@Param("subtaskId") Long subtaskId, @Param("sessionId") String sessionId, @Param("at") Instant at);
}
