package com.bifos.assistant.task.application;

import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.task.domain.TaskSchedule;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.task.application.dto.RunNowResult;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.task.config.TaskProperties;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 예정 시각이 된 작업의 발화를 {@code task_run} 줄로 한 번만 만든다(ADR-077).
 *
 * <p>규칙은 {@code docs/features/proactive/schedule/flow.md} 의 「발화」 가 갖는다. 발화는 짧은 트랜잭션이고 turn 은 {@link TaskRunStarter} 가
 * 트랜잭션 밖에서 연다. 작업마다 트랜잭션 하나에서 줄을 잠그고 다시 읽는다. 한 작업의 실패는 그 작업만
 * 되돌리고 다음 tick 에 다시 시도된다. 같은 {@code (task_id, scheduled_for)} 줄은 먼저 보고 거르며, 유일 제약이 마지막
 * 방어선이다.
 *
 * <p>「지금 실행」({@link #fireNow}, {@link #fireBriefingNow})과 품질 평가의 즉시 발화({@link BriefingSchedules})도 여기서 만든다. 발화 줄만 지금 시각으로
 * 만들고 시작은 정해 둔 발화와 같은 {@link TaskRunStarter} 가 맡아 권한과 도구 판정이 예약 때와 같다. 작업의 다음 예정 시각과 반복 설정은 건드리지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TaskFiring {

    /** 하루 발화 수를 세는 기간이다. */
    private static final Duration DAY = Duration.ofHours(24);
    private static final Set<TaskRunStatus> OPEN = Set.of(TaskRunStatus.QUEUED, TaskRunStatus.RUNNING);

    private final ServiceTimeProperties serviceTime;
    private final TaskRepository tasks;
    private final TaskRunRepository runs;
    private final ProactiveCheckRepository checks;
    private final AppUserRepository users;
    private final TaskNotices notices;
    private final TaskProperties properties;
    private final TransactionTemplate transactions;
    private final TaskRunStarter starter;
    private final Clock clock;


    /**
     * {@code now} 에 다음 예정 시각이 지났고 상태가 {@code ACTIVE}인 작업을 예정 시각 순으로 처리한다.
     *
     * @return 새로 만든 발화 줄 수. 건너뛴 줄도 센다
     */
    public int fireDue(Instant now) {
        List<Long> due = tasks.findDueIds(now, TaskState.ACTIVE);
        int created = 0;
        for (Long taskId : due) {
            try {
                // 트랜잭션 밖에서 읽는다. 안에서 먼저 읽으면 잠금을 기다린 뒤에도 기다리기 전의 값을 본다
                Long ownerUserId = tasks.findOwnerUserIdById(taskId).orElseThrow();
                if (Boolean.TRUE.equals(transactions.execute(status -> fireOne(taskId, ownerUserId, now)))) {
                    created++;
                }
            } catch (RuntimeException ex) {
                log.warn("예약 작업을 발화하지 못했다 taskId={}", taskId, ex);
            }
        }
        return created;
    }


    /**
     * 작업 하나를 잠그고 다시 읽어 발화한다. 부르는 쪽의 트랜잭션 안에서 돈다. 발화 줄과 알림의 외래 키가 사용자 줄을 잠그므로, 고치기와 다시 켜기({@link TaskService})처럼
     * 사용자 줄을 먼저 잠근다.
     *
     * @return 새 줄을 만들었으면 true
     */
    private boolean fireOne(Long taskId, Long ownerUserId, Instant now) {
        users.findByIdForUpdate(ownerUserId);
        Task task = tasks.findByIdForUpdate(taskId).orElse(null);
        if (task == null
            || task.nextFireAt() == null
            || task.nextFireAt().isAfter(now)) {
            return false;
        }
        if (task.state() != TaskState.ACTIVE) {
            return false;
        }
        ZoneId zone = serviceTime.zone();
        CronExpression cron = task.type() == TriggerType.CRON ? TaskSchedule.parseCron(task.cronExpr()) : null;
        Instant scheduled = task.nextFireAt();
        TaskRunStatus outcome = TaskRunStatus.QUEUED;
        TaskRunReason reason = null;
        // 종료일 뒤에 다시 뜬 서버는 밀린 회차를 늦게 돌리지 않는다. 마지막 회차가 유예 안이면 제때다
        boolean ended = task.ended(now, zone);
        if (isLate(scheduled, now)) {
            // 여러 회차가 밀렸으면 가장 늦은 회차로 정한다. 그 회차가 유예 안이면 SKIP 이어도 놓친 것이 아니다
            Instant latest = cron == null ? null : TaskSchedule.latestAtOrBefore(cron, zone, scheduled,
                ended ? TaskSchedule.endOf(task.endDate(), zone).minusNanos(1) : now);
            Instant last = latest == null ? scheduled : latest;
            if ((ended || task.missedPolicy() == MissedPolicy.SKIP) && isLate(last, now)) {
                outcome = TaskRunStatus.SKIPPED;
                reason = TaskRunReason.MISSED;
            } else {
                scheduled = last;
            }
        }
        Instant next = cron == null ? null : TaskSchedule.nextUntil(cron, zone, now, task.endDate());
        task.advance(scheduled, next);
        if (runs.existsByTaskIdAndScheduledFor(task.id(), scheduled)) {
            return false;
        }
        if (outcome == TaskRunStatus.QUEUED && reachedDailyLimit(task, now)) {
            outcome = TaskRunStatus.SKIPPED;
            reason = TaskRunReason.DAILY_LIMIT;
        }
        TaskRun run = outcome == TaskRunStatus.QUEUED
            ? TaskRun.queued(task.id(), task.ownerUserId(), scheduled, now)
            : TaskRun.skipped(task.id(), task.ownerUserId(), scheduled, reason, now);
        runs.saveAndFlush(run);
        notices.announce(task, run);
        return true;
    }


    /** 예정 시각이 놓친 발화의 유예를 넘겼는가. */
    private boolean isLate(Instant scheduled, Instant now) {
        return scheduled.plus(properties.missedGrace()).isBefore(now);
    }


    /**
     * 그 주인이 24시간 안에 건너뛰지 않은 발화와 모델을 부른 사건 실행(ADR-20261105 / event-watch)을 합쳐 상한만큼 만들었는가. 모델 없이 끝난
     * 사건 감지 확인은 줄을 남기지 않아 세지 않는다. 아침 브리핑은 상한을 받지 않고 그 발화도 세지 않는다.
     */
    private boolean reachedDailyLimit(Task task, Instant now) {
        if (task.kind() == TaskKind.BRIEFING) {
            return false;
        }
        long recent = runs.countRecentExcludingKind(
            task.ownerUserId(), now.minus(DAY), TaskRunStatus.SKIPPED, TaskKind.BRIEFING)
            + checks.countByUserIdAndTriggerAndStartedAtAfter(task.ownerUserId(), CheckTrigger.EVENT, now.minus(DAY));
        return recent >= properties.maxRunsPerDay();
    }


    /** 요청자의 예약 작업이나 지켜보기를 한 번 돌린다. 남의 작업, 없는 작업, 지운 작업은 같은 {@code TASK_NOT_FOUND} 다. */
    public RunNowResult fireNow(CurrentUser user, UUID taskId) {
        return press(user, () -> tasks.findByPublicIdAndOwnerUserIdAndKindInForUpdate(taskId, user.id(), TaskKind.USER_KINDS));
    }


    /** 요청자의 아침 브리핑을 한 번 돌린다. 브리핑 줄은 부르는 쪽이 먼저 만든다. */
    public RunNowResult fireBriefingNow(CurrentUser user) {
        return press(user, () -> tasks.findByOwnerUserIdAndKindForUpdate(user.id(), TaskKind.BRIEFING));
    }


    private RunNowResult press(CurrentUser user, Supplier<Optional<Task>> lockTask) {
        // 끝난 살펴보기의 발화 줄은 다음 간격까지 RUNNING 으로 남는다. 그 줄을 진행 중으로 세지 않게 잠그기 전에 닫는다
        starter.closeEndedChecks(clock.instant());
        AtomicReference<RunNowResult> refused = new AtomicReference<>();
        Long runId = fireChosen(now -> {
            // 사용자 줄, 작업 줄 순서로 잠근 뒤에 센다. 두 번 누른 요청은 여기서 기다렸다가 앞 요청의 발화 줄을 본다
            users.findByIdForUpdate(user.id());
            Task task = lockTask.get().filter(found -> !found.archived())
                .orElseThrow(() -> new ApiException(ErrorCode.TASK_NOT_FOUND, "this task does not exist"));
            refused.set(refusal(task, now));
            return refused.get() == null ? task : null;
        });
        return runId == null ? refused.get() : RunNowResult.of(runs.findById(runId).orElseThrow());
    }


    /** 새 발화를 만들지 않을 까닭이다. 만들어도 되면 null 이다. 놓친 발화와 읽지 않은 보고는 사람이 누른 실행을 막지 않는다. */
    private RunNowResult refusal(Task task, Instant now) {
        if (task.state() != TaskState.ACTIVE) {
            return RunNowResult.skipped(TaskRunReason.PAUSED);
        }
        if (runs.existsByTaskIdAndStatusIn(task.id(), OPEN)) {
            return RunNowResult.alreadyRunning();
        }
        return reachedDailyLimit(task, now) ? RunNowResult.skipped(TaskRunReason.DAILY_LIMIT) : null;
    }


    /**
     * 고른 작업의 발화 줄을 지금 시각으로 만들고 정해 둔 발화와 같은 시작으로 연다. 바쁘거나 배포 중이면 줄이 기다림으로 남아 다음 간격이 다시 연다.
     *
     * @param choose 발화 줄과 같은 트랜잭션에서 작업을 고른다. null 이면 발화하지 않는다
     * @return 만든 발화 줄 번호. 발화하지 않았으면 null
     */
    Long fireChosen(Function<Instant, Task> choose) {
        Instant now = clock.instant();
        Long runId = transactions.execute(status -> {
            Task task = choose.apply(now);
            return task == null ? null : runs.saveAndFlush(TaskRun.queued(task.id(), task.ownerUserId(), now, now)).id();
        });
        if (runId != null) {
            starter.advanceOne(runId, now);
        }
        return runId;
    }
}
