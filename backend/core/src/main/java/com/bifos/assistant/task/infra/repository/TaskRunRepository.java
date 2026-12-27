package com.bifos.assistant.task.infra.repository;

import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TaskRunRepository extends JpaRepository<TaskRun, Long> {

    /** 그 작업의 발화를 예정 시각의 역순으로 읽는다. 같은 시각이면 번호가 큰 쪽이 앞이다. 개수는 {@code pageable} 이 정한다. */
    List<TaskRun> findByTaskIdOrderByScheduledForDescIdDesc(Long taskId, Pageable pageable);


    /** 그 작업의 그 시각 앞 회차를 늦은 것부터 읽는다. 그 까닭으로 끝난 회차는 뺀다. 이어진 실패를 한 번만 알리려고 본다. 개수는 {@code pageable} 이 정한다. */
    @Query("select r from TaskRun r where r.taskId = :taskId and r.scheduledFor < :before and (r.reason is null or r.reason not in :excluded)"
        + " order by r.scheduledFor desc, r.id desc")
    List<TaskRun> findBeforeExcept(
        @Param("taskId") Long taskId, @Param("before") Instant before, @Param("excluded") Collection<TaskRunReason> excluded, Pageable pageable);


    /** 그 작업의 그 상태들 가운데 가장 늦은 발화다. 돌아 본 회차만 볼 때 쓴다. */
    Optional<TaskRun> findFirstByTaskIdAndStatusInOrderByScheduledForDescIdDesc(Long taskId, Collection<TaskRunStatus> statuses);


    /** 그 작업이 살펴보기로 끝까지 본 가장 늦은 회차다. */
    Optional<TaskRun> findFirstByTaskIdAndStatusAndProactiveCheckIdIsNotNullOrderByScheduledForDescIdDesc(Long taskId, TaskRunStatus status);


    /** 그 작업이 새 소식을 알린 가장 늦은 회차다. 조용히 끝낸 회차는 까닭이 있다. */
    Optional<TaskRun> findFirstByTaskIdAndStatusAndReasonIsNullAndProactiveCheckIdIsNotNullOrderByScheduledForDescIdDesc(
        Long taskId, TaskRunStatus status);


    /** 그 살펴보기 줄로 확인한 발화다. */
    Optional<TaskRun> findFirstByProactiveCheckId(Long proactiveCheckId);


    /** 그 상태의 발화를 예정 시각 순으로 읽는다. 같은 시각이면 번호가 작은 쪽이 앞이다. */
    List<TaskRun> findByStatusOrderByScheduledForAscIdAsc(TaskRunStatus status);


    /** 그 루트 실행으로 도는 발화다. 상태 색인으로 도는 줄만 훑는다. */
    Optional<TaskRun> findFirstByStatusAndExecutionId(TaskRunStatus status, Long executionId);


    /** 그 상태의 발화 수다. 배포 전에 끊길 일을 셀 때 쓴다. */
    long countByStatus(TaskRunStatus status);


    /** 끝난 먼저 살펴보기와 결과를 아직 맞추지 못한 깨우기 발화다. */
    List<TaskRun> findByStatusAndProactiveCheckIdIsNotNull(TaskRunStatus status);


    /** 그 작업의 그 예정 시각 줄이 이미 있는가. 유일 제약에 닿기 전에 본다. */
    boolean existsByTaskIdAndScheduledFor(Long taskId, Instant scheduledFor);


    /** 그 작업에 그 상태들의 발화가 있는가. 「지금 실행」 이 기다리거나 도는 회차 위에 새 회차를 만들지 않게 본다. */
    boolean existsByTaskIdAndStatusIn(Long taskId, Collection<TaskRunStatus> statuses);


    /**
     * 그 사용자가 {@code after} 뒤에 만든 발화 가운데 그 상태가 아닌 것의 수다. 하루 발화 수를 셀 때 {@code SKIPPED} 를
     * 넘긴다.
     */
    long countByOwnerUserIdAndCreatedAtAfterAndStatusNot(Long ownerUserId, Instant after, TaskRunStatus status);


    /**
     * {@link #countByOwnerUserIdAndCreatedAtAfterAndStatusNot} 와 같되 그 종류 작업의 발화는 세지 않는다. 아침 브리핑은 하루 발화 수에 들지
     * 않는다.
     */
    @Query("select count(r) from TaskRun r where r.ownerUserId = :ownerUserId and r.createdAt > :after and r.status <> :status"
        + " and not exists (select t.id from Task t where t.id = r.taskId and t.kind = :excluded)")
    long countRecentExcludingKind(
        @Param("ownerUserId") Long ownerUserId,
        @Param("after") Instant after,
        @Param("status") TaskRunStatus status,
        @Param("excluded") TaskKind excluded);


    /** 상태를 바꾸기 전에 줄을 잠그고 다시 읽는다. 두 tick 이나 끝난 turn 과 기동 정리가 같은 줄을 함께 바꾸지 않는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from TaskRun r where r.id = :id")
    Optional<TaskRun> findByIdForUpdate(@Param("id") Long id);


    /** 그 번호들 가운데 발화의 루트 실행인 번호를 읽는다. 예약 작업이 연 turn 을 가릴 때 쓴다. */
    @Query("select r.executionId from TaskRun r where r.executionId in :executionIds")
    List<Long> findExecutionIdsIn(@Param("executionIds") Collection<Long> executionIds);


    /** 그 사용자의 발화 가운데 그 실행들로 돈 것이다. */
    List<TaskRun> findByOwnerUserIdAndExecutionIdIn(Long ownerUserId, Collection<Long> executionIds);


    /** 그 사용자의 그 공개 번호의 발화다. */
    Optional<TaskRun> findByPublicIdAndOwnerUserId(UUID publicId, Long ownerUserId);


    /** 그 루트 실행이 사용자가 만든 그 종류 작업의 발화인가. 플러그인 선언으로 만든 작업과 살펴보기를 연 발화는 뺀다. */
    @Query("select count(r) > 0 from TaskRun r join Task t on t.id = r.taskId where r.executionId = :executionId"
        + " and r.proactiveCheckId is null and t.kind = :kind and t.connectorOrigin.connectorId is null")
    boolean existsUserTurn(@Param("executionId") Long executionId, @Param("kind") TaskKind kind);


    /** 도는 발화에 그 turn 의 루트 실행을 적는다. 이미 끝난 줄은 바꾸지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update TaskRun r set r.executionId = :executionId where r.id = :id and r.status = :running")
    int recordExecution(@Param("id") Long id, @Param("executionId") Long executionId, @Param("running") TaskRunStatus running);


    /**
     * 그 작업의 기다리는 발화 줄을 한 문장으로 건너뜀으로 닫는다. 지금 {@code QUEUED} 인 줄만 바꿔, 그 사이 시작 단계가 {@code RUNNING} 으로 바꾼 줄은
     * 덮어쓰지 않는다(rule-68). 평가 사용자의 브리핑 줄을 끄거나 다시 발화하기 전에 쓴다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update TaskRun r set r.status = :skipped, r.reason = :reason, r.finishedAt = :now"
        + " where r.taskId = :taskId and r.status = :queued")
    int skipQueuedOfTask(@Param("taskId") Long taskId, @Param("queued") TaskRunStatus queued, @Param("skipped") TaskRunStatus skipped,
        @Param("reason") TaskRunReason reason, @Param("now") Instant now);


    /** 사용자 정리 때 그 사용자의 예약 작업 실행 이력을 모두 지운다(ADR-20261101 / user-purge). 지운 행 수를 돌려준다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from TaskRun r where r.ownerUserId = :userId")
    int deleteAllOfOwner(@Param("userId") Long userId);


    /**
     * 그 작업의 다른 발화 가운데 {@code after} 뒤에 시작해 성공한 가장 늦은 발화의 시작 시각이다. 연결이 만든 작업의 「직전 실행 시각」 이다
     * (docs/features/proactive/spending-review/design.md 의 「발화」). 없으면 null 이다.
     */
    @Query("select max(r.startedAt) from TaskRun r where r.taskId = :taskId and r.id <> :runId and r.status = :status"
        + " and r.startedAt > :after")
    Instant findLatestStartedAt(
        @Param("taskId") Long taskId, @Param("runId") Long runId, @Param("status") TaskRunStatus status, @Param("after") Instant after);
}
