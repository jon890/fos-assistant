package com.bifos.assistant.task.infra;

import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TaskRunRepository extends JpaRepository<TaskRun, Long> {

    /** 그 작업의 발화를 예정 시각의 역순으로 읽는다. 같은 시각이면 번호가 큰 쪽이 앞이다. 개수는 {@code pageable} 이 정한다. */
    List<TaskRun> findByTaskIdOrderByScheduledForDescIdDesc(Long taskId, Pageable pageable);


    /** 그 상태의 발화를 예정 시각 순으로 읽는다. 같은 시각이면 번호가 작은 쪽이 앞이다. */
    List<TaskRun> findByStatusOrderByScheduledForAscIdAsc(TaskRunStatus status);


    /** 끝난 먼저 살펴보기와 결과를 아직 맞추지 못한 깨우기 발화다. */
    List<TaskRun> findByStatusAndProactiveCheckIdIsNotNull(TaskRunStatus status);


    /** 그 작업의 그 예정 시각 줄이 이미 있는가. 유일 제약에 닿기 전에 본다. */
    boolean existsByTaskIdAndScheduledFor(Long taskId, Instant scheduledFor);


    /**
     * 그 사용자가 {@code after} 뒤에 만든 발화 가운데 그 상태가 아닌 것의 수다. 하루 발화 수를 셀 때 {@code SKIPPED} 를
     * 넘긴다.
     */
    long countByOwnerUserIdAndCreatedAtAfterAndStatusNot(Long ownerUserId, Instant after, TaskRunStatus status);


    /** 상태를 바꾸기 전에 줄을 잠그고 다시 읽는다. 두 tick 이나 끝난 turn 과 기동 정리가 같은 줄을 함께 바꾸지 않는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from TaskRun r where r.id = :id")
    Optional<TaskRun> findByIdForUpdate(@Param("id") Long id);


    /** 그 번호들 가운데 발화의 루트 실행인 번호를 읽는다. 예약 작업이 연 turn 을 가릴 때 쓴다. */
    @Query("select r.executionId from TaskRun r where r.executionId in :executionIds")
    List<Long> findExecutionIdsIn(@Param("executionIds") Collection<Long> executionIds);


    /**
     * 그 대화에 사람의 질문 없이 Hermes 로 보낸 루트 실행 가운데 예약 발화의 실행이 아닌 것의 수다(single-chat-ui 스펙 DECISION52).
     * 조건은 {@code ExecutionQuestionRepository.countRunsWithoutQuestion} 과 같고 {@code task_run} 이 가리키는 실행만 뺀다.
     */
    @Query(
        value = """
                select count(*) from agent_execution e
                 where e.conversation_id = :conversationId
                   and e.parent_execution_id is null
                   and e.hermes_run_id is not null
                   and e.question_message_id is null
                   and not exists (select 1 from task_run r where r.execution_id = e.id)
                """,
        nativeQuery = true)
    long countUnaskedRootsBesidesScheduled(@Param("conversationId") Long conversationId);


    /** 사용자 정리 때 그 사용자의 예약 작업 실행 이력을 모두 지운다(ADR-20261101 / user-purge). 지운 행 수를 돌려준다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from TaskRun r where r.ownerUserId = :userId")
    int deleteAllOfOwner(@Param("userId") Long userId);
}
