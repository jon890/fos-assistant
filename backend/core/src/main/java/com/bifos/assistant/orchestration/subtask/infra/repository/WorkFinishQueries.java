package com.bifos.assistant.orchestration.subtask.infra.repository;

import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 일 전체의 마무리와 그만둠 표시, 결과 답을 전할 일을 찾는 쿼리다(docs/features/agent/multi-task-card/design.md 의 「일 하나의 결과 답」).
 *
 * <p>{@link DelegatedSubtaskRepository} 가 이어받아 빈 하나로 쓴다. 조건부 전이와 시각의 규칙도 그 저장소와 같다.
 */
interface WorkFinishQueries {
    /** 되살린 줄이 있는 일의 마무리를 지운다. 모두 끝나면 마무리와 결과 답을 다시 정한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.workFinishedAt = null, s.workFinishReason = null, s.startFailurePending = false
            where s.workId = :workId and s.workFinishedAt is not null
            """)
    int clearWorkFinished(@Param("workId") Long workId);


    /** 일 전체를 그만둔 시각을 그 일의 모든 줄에 적는다. 이미 적혔으면 바꾸지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.workStoppedAt = :now
            where s.workId = :workId and s.workStoppedAt is null
            """)
    int markWorkStopped(@Param("workId") Long workId, @Param("now") Instant now);


    /** 일의 모든 줄에 마무리 시각을 적는다. 바꾼 줄이 있으면 이 호출이 마무리한 쪽이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.workFinishedAt = :now,
                s.startFailurePending = case when s.seq = 0 then :startFailure else false end
            where s.workId = :workId and s.workFinishedAt is null
            """)
    int markWorkFinished(@Param("workId") Long workId, @Param("now") Instant now, @Param("startFailure") boolean startFailure);


    /** 전달할 실행 없이 시작에 실패한 줄을 처음 받아 간 쪽만 한 줄을 바꾼다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.startFailurePending = false, s.startFailureReceiverId = :receiverId
            where s.id = :workId and s.startFailurePending = true
            """)
    int claimStartFailure(@Param("workId") Long workId, @Param("receiverId") Long receiverId);


    boolean existsByIdAndStartFailureReceiverId(Long id, Long receiverId);


    /** 로그인 만료가 마지막 전이면 모든 줄에 마무리 시각과 첫 줄의 이유를 함께 남긴다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.workFinishedAt = :now,
                s.workFinishReason = case when s.seq = 0 then 'LOGIN_EXPIRED' else s.workFinishReason end
            where s.workId = :workId and s.workFinishedAt is null
            """)
    int markWorkFinishedForLoginExpiry(@Param("workId") Long workId, @Param("now") Instant now);


    /**
     * 그 대화에서 결과 답을 아직 전하지 않은 일이다. 마무리했고 그만두지 않았고 끝남이나 실패가 있으며, 실행 기록이나 첫 줄에 전할 결과가 남아 있다.
     * 마무리 순이다(docs/features/agent/multi-task-card/design.md 의 「일 하나의 결과 답」).
     */
    @Query(value = """
            select s.work_id from delegated_subtask s
            where s.conversation_id = :conversationId and s.seq = 0
              and s.work_finished_at is not null and s.work_stopped_at is null
              and (s.work_finish_reason is null or s.work_finish_reason <> 'LOGIN_EXPIRED')
              and exists (select 1 from delegated_subtask d where d.work_id = s.work_id
                          and d.status in ('SUCCEEDED', 'FAILED'))
              and (s.start_failure_pending = true or exists (select 1 from agent_execution e join delegated_subtask x on x.id = e.subtask_id
                          where x.work_id = s.work_id and e.result_delivered_at is null))
            order by s.work_finished_at, s.work_id
            """, nativeQuery = true)
    List<Long> findUndeliveredWorkIds(@Param("conversationId") Long conversationId);


    /** {@code since} 뒤에 마무리했는데 하위 작업 실행 줄 가운데 전했다는 표시가 빈 것이 남은 일의 첫 줄이다. 결과 답이 없는 일도 든다. 훑기가 다시 본다. */
    @Query(value = """
            select s.* from delegated_subtask s
            where s.seq = 0 and s.work_finished_at > :since
              and s.work_finish_reason is null
              and (s.start_failure_pending = true or exists (select 1 from agent_execution e join delegated_subtask x on x.id = e.subtask_id
                          where x.work_id = s.work_id and e.result_delivered_at is null))
            order by s.work_finished_at, s.work_id
            """, nativeQuery = true)
    List<DelegatedSubtask> findFinishedWithUndeliveredRuns(@Param("since") Instant since);
}
