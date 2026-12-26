package com.bifos.assistant.task.domain;

import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

/**
 * 발화 한 번이다(ADR-077).
 *
 * <p>같은 작업의 같은 예정 시각은 한 줄뿐이다.
 *
 * <p>시각 칸은 {@code DATETIME(6)} 이라 마이크로초까지만 둔다.
 */
@Entity
@Table(
    name = "task_run",
    uniqueConstraints = {
        @UniqueConstraint(name = "uk_task_run_public_id", columnNames = "public_id"),
        @UniqueConstraint(
            name = "uk_task_run_task_scheduled",
            columnNames = {"task_id", "scheduled_for"})
    })
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TaskRun {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 화면과 API 가 쓰는 발화 번호다. 넣을 때 Hibernate 가 v7 을 채운다. */
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "public_id", nullable = false, updatable = false, columnDefinition = "BINARY(16)")
    private UUID publicId;

    /** 작업은 지워도 줄이 남으므로 외래 키를 둔다. */
    @Column(name = "task_id", nullable = false, updatable = false)
    private Long taskId;

    /** 그 발화 때의 작업 주인이다. 하루 발화 수를 조인 없이 센다. */
    @Column(name = "owner_user_id", nullable = false, updatable = false)
    private Long ownerUserId;

    @Column(name = "scheduled_for", nullable = false, updatable = false)
    private Instant scheduledFor;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private TaskRunStatus status;

    /** {@code SKIPPED} 와 {@code FAILED} 의 까닭이다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "reason", length = 32)
    private TaskRunReason reason;

    /** 결과를 남긴 대화다. 시작 전에 끝난 줄은 비어 있을 수 있다. */
    @Column(name = "conversation_id")
    private Long conversationId;

    /**
     * 이 발화의 루트 실행 번호다. turn 이 실행 줄을 만들면 Hermes 로 보내기 전에 적는다. 도는 동안의 도구 판정이 이 값으로 예약 작업의 실행을 알아본다.
     * 스킬 맡기기는 끝날 때 적는다.
     */
    @Column(name = "execution_id")
    private Long executionId;

    /** {@code CHECK} 나 {@code WATCH} 작업이 연 먼저 살펴보기 줄. 끝난 뒤 실행 번호와 상태를 회복할 때 쓴다. */
    @Column(name = "proactive_check_id")
    private Long proactiveCheckId;

    /** 이 발화의 지시가 시킨 쓰기 도구의 등록 이름이다. 시킨 것이 없거나 읽지 못했으면 null 이고 발화는 읽기만 한다. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "directed_writes", columnDefinition = "TEXT")
    @Getter(AccessLevel.NONE)
    private List<String> directedWrites;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;


    /** 열기를 기다리는 발화다. */
    public static TaskRun queued(Long taskId, Long ownerUserId, Instant scheduledFor, Instant now) {
        return created(taskId, ownerUserId, scheduledFor, TaskRunStatus.QUEUED, null, now);
    }


    /** 열지 않고 건너뛴 발화다. 만든 때가 끝난 때다. */
    public static TaskRun skipped(
        Long taskId, Long ownerUserId, Instant scheduledFor, TaskRunReason reason, Instant now) {
        TaskRun run = created(
            taskId,
            ownerUserId,
            scheduledFor,
            TaskRunStatus.SKIPPED,
            Objects.requireNonNull(reason, "reason"),
            now);
        run.finishedAt = run.createdAt;
        return run;
    }


    /** 이 발화가 결과를 남길 대화를 적는다. 열지 못해 다음 tick 에 다시 볼 때 같은 대화를 쓴다. */
    public void useConversation(Long conversationId) {
        this.conversationId = Objects.requireNonNull(conversationId, "conversationId");
    }


    /** 도는 발화의 지시가 시킨 쓰기를 적는다. */
    public void directWrites(List<String> tools) {
        if (status != TaskRunStatus.RUNNING) {
            throw new IllegalStateException("only a running task run can hold directed writes");
        }
        directedWrites = tools.isEmpty() ? null : List.copyOf(tools);
    }


    /** 이 발화의 지시가 시킨 쓰기 도구의 등록 이름이다. 없으면 빈 목록이다. */
    public List<String> directedWrites() {
        return directedWrites == null ? List.of() : directedWrites;
    }


    /** 깨우기가 연 먼저 살펴보기 줄을 적는다. */
    public void useProactiveCheck(Long checkId) {
        proactiveCheckId = Objects.requireNonNull(checkId, "checkId");
    }


    /** 발화가 미리 만든 빈 대화를 지웠을 때만 부른다. */
    public void forgetConversation() {
        this.conversationId = null;
    }


    /** turn 잠금을 얻어 연다. */
    public void start(Instant now) {
        this.status = TaskRunStatus.RUNNING;
        this.startedAt = micros(now);
    }


    /** turn 이 답을 마쳤다. */
    public void succeed(Long executionId, Instant now) {
        finish(TaskRunStatus.SUCCEEDED, null, executionId, now);
    }


    /** 예약 작업의 turn 을 마쳤고 보고할 결과가 없다. */
    public void succeedQuietly(Long executionId, Instant now) {
        finish(TaskRunStatus.SUCCEEDED, TaskRunReason.NOTHING_TO_REPORT, executionId, now);
    }


    /** 사용자가 turn 을 중지했다. */
    public void cancel(Long executionId, Instant now) {
        finish(TaskRunStatus.CANCELLED, null, executionId, now);
    }


    /** turn 이 예외로 끝났거나 도는 중에 서버가 다시 시작됐다. */
    public void fail(TaskRunReason reason, Instant now) {
        finish(TaskRunStatus.FAILED, Objects.requireNonNull(reason, "reason"), executionId, now);
    }


    /** turn 이 실행 줄을 만든 뒤 예외로 끝났다. 그 루트 실행을 적어 기억 판정이 예약 발화의 실행으로 알아보게 한다. */
    public void fail(TaskRunReason reason, Long rootExecutionId, Instant now) {
        finish(
            TaskRunStatus.FAILED, Objects.requireNonNull(reason, "reason"),
            rootExecutionId == null ? executionId : rootExecutionId, now);
    }


    /** 열지 않고 건너뛴다. */
    public void skip(TaskRunReason reason, Instant now) {
        finish(TaskRunStatus.SKIPPED, Objects.requireNonNull(reason, "reason"), executionId, now);
    }


    private void finish(TaskRunStatus finalStatus, TaskRunReason why, Long rootExecutionId, Instant now) {
        this.status = finalStatus;
        this.reason = why;
        this.executionId = rootExecutionId;
        this.finishedAt = micros(now);
    }


    private static Instant micros(Instant instant) {
        return Objects.requireNonNull(instant, "now").truncatedTo(ChronoUnit.MICROS);
    }


    private static TaskRun created(
        Long taskId,
        Long ownerUserId,
        Instant scheduledFor,
        TaskRunStatus status,
        TaskRunReason reason,
        Instant now) {
        TaskRun run = new TaskRun();
        run.taskId = Objects.requireNonNull(taskId, "taskId");
        run.ownerUserId = Objects.requireNonNull(ownerUserId, "ownerUserId");
        run.scheduledFor = Objects.requireNonNull(scheduledFor, "scheduledFor").truncatedTo(ChronoUnit.MICROS);
        run.status = status;
        run.reason = reason;
        run.createdAt = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
        return run;
    }
}
