package com.bifos.assistant.usage.execution.infra.repository;

import com.bifos.assistant.usage.execution.infra.projection.DelegatedAskRow;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 실행 줄의 질문 칸({@code ask_text}, {@code ask_key_id}, {@code asked_at}, {@code ask_notified_at}, {@code ask_answered_at})만 다루는
 * 저장소다(docs/features/agent/delegated-ask/design.md 의 「질문의 저장」).
 *
 * <p>엔티티는 칸을 {@code ExecutionAsk} 로 읽기 전용으로만 매핑한다. 실행 줄은 끝날 때 엔티티로 다시 저장되는데, 쓰기까지 매핑하면 그 저장이 답을 덮을 수
 * 있다(rule-68). 쓰기는 여기 native update 가 칸마다 비었을 때만 한다. 읽기는 JPQL 이라 시각이 DB 종류와 상관없이 {@code Instant} 로 온다.
 * 트랜잭션은 부르는 쪽이 연다.
 *
 * <p>같은 session 이 뒤에 새 질문을 올렸으면 답하지 않은 앞 질문은 새 질문이 대신해 닫힌 것이다. 답 없이 실패한 실행의 질문은 닫혔으므로 앞 질문을 대신하지 않는다({@code DelegatedAsks} 와 같은 규칙).
 */
public interface DelegatedAskRepository extends Repository<AgentExecution, Long> {

    /** 같은 차례에서 화면을 받은 뒤 생긴 미응답 질문을 찾는다. */
    @Query("""
            select count(e) > 0 from AgentExecution e
            where e.userId = :userId and e.status <> 'FAILED' and e.ask.askedAt >= :since and e.ask.answeredAt is null and e.ask.text is not null
              and ((:subtaskId is not null and e.subtaskId = :subtaskId)
                or (e.subtaskId is null and (e.id = :rootId or e.rootExecutionId = :rootId)))
              and not exists (select later.id from AgentExecution later where later.subtaskId = e.subtaskId
                    and later.hermesSessionId = e.hermesSessionId and later.ask.askedAt > e.ask.askedAt
                    and (later.status <> 'FAILED' or later.ask.answeredAt is not null))
            """)
    boolean hasOpenForBrowser(@Param("userId") Long userId, @Param("subtaskId") Long subtaskId, @Param("rootId") Long rootId,
        @Param("since") Instant since);


    /** 그 사용자가 {@code since} 뒤에 받고 아직 답하지 않은 질문이 있는가. 그만뒀거나 끝난 하위 작업의 질문과 고쳐 다시 맡기기 전의 질문은 답할 수 없어 세지 않는다. */
    @Query("""
            select count(e) > 0 from AgentExecution e
            where e.userId = :userId and e.status <> 'FAILED' and e.ask.askedAt >= :since and e.ask.answeredAt is null and e.ask.text is not null
              and exists (select s.id from DelegatedSubtask s
                    where s.id = e.subtaskId and e.ask.askedAt >= s.queuedAt and s.status in ('RUNNING', 'WAITING', 'PAUSED', 'BROWSER_WAIT'))
              and not exists (select later.id from AgentExecution later where later.subtaskId = e.subtaskId
                    and later.hermesSessionId = e.hermesSessionId and later.ask.askedAt > e.ask.askedAt
                    and (later.status <> 'FAILED' or later.ask.answeredAt is not null))
            """)
    boolean existsOpenSince(@Param("userId") Long userId, @Param("since") Instant since);


    /** 질문을 적는다. 이미 질문을 올린 실행이면 바꾸지 않고 0 이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            update agent_execution set ask_text = :text, ask_key_id = :keyId, asked_at = :at
            where id = :id and asked_at is null
            """, nativeQuery = true)
    int open(@Param("id") Long executionId, @Param("text") String text, @Param("keyId") Long keyId, @Param("at") Instant at);


    /** 질문 알림을 만든 시각을 적는다. 이미 적혔으면 0 이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "update agent_execution set ask_notified_at = :at where id = :id and asked_at is not null and ask_notified_at is null and ask_answered_at is null",
        nativeQuery = true)
    int markNotified(@Param("id") Long executionId, @Param("at") Instant at);


    /** 이 사용자가 아직 답하지 않은 질문 가운데 아침 알림을 기다리는 것이다. */
    @Query(value = """
            select e.id from agent_execution e join delegated_subtask s on e.subtask_id = s.id
            join conversation c on c.id = e.conversation_id and c.user_id = e.user_id and c.deleted_at is null
            where e.user_id = :userId and e.status <> 'FAILED' and e.asked_at >= s.queued_at and e.ask_notified_at is null
                and e.ask_answered_at is null and e.ask_text is not null
                and s.status in ('RUNNING', 'WAITING', 'PAUSED', 'BROWSER_WAIT')
                and not exists (select 1 from agent_execution later where later.subtask_id = e.subtask_id
                    and later.hermes_session_id = e.hermes_session_id and later.asked_at > e.asked_at
                    and (later.status <> 'FAILED' or later.ask_answered_at is not null))
            order by e.id
            """, nativeQuery = true)
    List<Long> pendingNotices(@Param("userId") Long userId);


    /** 답을 질문 글과 함께 적는다. 질문이 없거나 이미 답했으면 0 이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            update agent_execution set ask_text = :text, ask_key_id = :keyId, ask_answered_at = :at
            where id = :id and status <> 'FAILED' and asked_at is not null and ask_answered_at is null and ask_text is not null
            """, nativeQuery = true)
    int answer(@Param("id") Long executionId, @Param("text") String text, @Param("keyId") Long keyId, @Param("at") Instant at);


    /**
     * 시작하는 실행의 입력을 만들고 실행 줄이 생기기까지의 사이에 받은 답의 시각을 뒤로 옮긴다. 그 답은 입력에 들지 않았을 수 있는데 시각이 실행 시작보다 앞이라, 그대로
     * 두면 실행 끝의 전이가 이미 넘긴 답으로 본다. 입력에 들었던 답이면 한 번 더 넘길 뿐이다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            update agent_execution set ask_answered_at = :at
            where subtask_id = :subtaskId and hermes_session_id = :sessionId and ask_answered_at >= :from and ask_answered_at < :at
            """, nativeQuery = true)
    int carryAnswers(@Param("subtaskId") Long subtaskId, @Param("sessionId") String sessionId, @Param("from") Instant from,
        @Param("at") Instant at);


    /** 그 하위 작업에 딸린 실행(자신과 그 안에서 맡긴 실행)이 올린 질문이다. 올린 순서다. */
    @Query(value = """
            select e.id as executionId, e.status as executionStatus, e.userId as userId, e.conversationId as conversationId, e.subtaskId as subtaskId,
                   p.subtaskId as parentSubtaskId, e.parentExecutionId as parentExecutionId, e.agentId as agentId,
                   e.hermesSessionId as hermesSessionId, e.runtimeSessionId as runtimeSessionId, e.ask.text as text, e.ask.keyId as keyId,
                   e.ask.askedAt as askedAt, e.ask.notifiedAt as notifiedAt, e.ask.answeredAt as answeredAt
            from AgentExecution e left join AgentExecution p on p.id = e.parentExecutionId
            where e.subtaskId = :subtaskId and e.ask.askedAt is not null
            order by e.ask.askedAt, e.id
            """)
    List<DelegatedAskRow> findBySubtask(@Param("subtaskId") Long subtaskId);


    /** 그 번호들 가운데 질문을 올린 실행이다. 카드가 읽는다. */
    @Query(value = """
            select e.id as executionId, e.status as executionStatus, e.userId as userId, e.conversationId as conversationId, e.subtaskId as subtaskId,
                   p.subtaskId as parentSubtaskId, e.parentExecutionId as parentExecutionId, e.agentId as agentId,
                   e.hermesSessionId as hermesSessionId, e.runtimeSessionId as runtimeSessionId, e.ask.text as text, e.ask.keyId as keyId,
                   e.ask.askedAt as askedAt, e.ask.notifiedAt as notifiedAt, e.ask.answeredAt as answeredAt
            from AgentExecution e left join AgentExecution p on p.id = e.parentExecutionId
            where e.id in (:ids) and e.ask.askedAt is not null
            order by e.ask.askedAt, e.id
            """)
    List<DelegatedAskRow> findByIds(@Param("ids") Collection<Long> executionIds);


    /** 그 대화 실행의 질문 글을 비운다. 시각 칸은 남겨 질문이 있었고 닫혔는지를 센다. 트랜잭션은 {@code ConversationExecutionPurge} 가 연다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            update agent_execution set ask_text = null, ask_key_id = null
            where conversation_id = :conversationId and ask_text is not null
            """, nativeQuery = true)
    int clearOf(@Param("conversationId") Long conversationId);
}
