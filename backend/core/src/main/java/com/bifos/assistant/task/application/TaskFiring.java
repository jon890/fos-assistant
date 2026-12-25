package com.bifos.assistant.task.application;

import com.bifos.assistant.task.domain.TaskSchedule;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.task.config.TaskProperties;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.TaskRepository;
import com.bifos.assistant.task.infra.TaskRunRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 예정 시각이 된 작업의 발화를 {@code task_run} 줄로 한 번만 만든다(ADR-077, ADR-20261016 / task-schedule-columns).
 *
 * <p>규칙은 {@code docs/features/proactive/schedule/flow.md} 의 「발화」 가 갖는다. 발화는 짧은 트랜잭션이고 turn 은 {@link TaskRunStarter} 가
 * 트랜잭션 밖에서 연다. 작업마다 트랜잭션 하나에서 줄을 잠그고 다시 읽는다. 한 작업의 실패는 그 작업만
 * 되돌리고 다음 tick 에 다시 시도된다. 같은 {@code (task_id, scheduled_for)} 줄은 먼저 보고 거르며, 유일 제약이 마지막
 * 방어선이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TaskFiring {

    /** 하루 발화 수를 세는 기간이다. */
    private static final Duration DAY = Duration.ofHours(24);

    private final ServiceTimeProperties serviceTime;
    private final TaskRepository tasks;
    private final TaskRunRepository runs;
    private final ProactiveCheckRepository checks;
    private final AppUserRepository users;
    private final TaskNotices notices;
    private final TaskProperties properties;
    private final TransactionTemplate transactions;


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
        if (isLate(scheduled, now)) {
            // 여러 회차가 밀렸으면 가장 늦은 회차로 정한다. 그 회차가 유예 안이면 SKIP 이어도 놓친 것이 아니다
            Instant latest = cron == null ? null : TaskSchedule.latestAtOrBefore(cron, zone, scheduled, now);
            Instant last = latest == null ? scheduled : latest;
            if (task.missedPolicy() == MissedPolicy.SKIP && isLate(last, now)) {
                outcome = TaskRunStatus.SKIPPED;
                reason = TaskRunReason.MISSED;
            } else {
                scheduled = last;
            }
        }
        Instant next = cron == null ? null : TaskSchedule.nextAfter(cron, zone, now);
        task.advance(scheduled, next);
        if (runs.existsByTaskIdAndScheduledFor(task.id(), scheduled)) {
            return false;
        }
        // 아침 브리핑은 하루 발화 상한을 받지 않는다(ADR-20261130 / morning-briefing).
        if (outcome == TaskRunStatus.QUEUED && task.kind() != TaskKind.BRIEFING && reachedDailyLimit(task, now)) {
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
     * 사건 감지 확인은 줄을 남기지 않아 세지 않는다. 아침 브리핑의 발화도 세지 않는다.
     */
    private boolean reachedDailyLimit(Task task, Instant now) {
        long recent = runs.countRecentExcludingKind(
            task.ownerUserId(), now.minus(DAY), TaskRunStatus.SKIPPED, TaskKind.BRIEFING)
            + checks.countByUserIdAndTriggerAndStartedAtAfter(task.ownerUserId(), CheckTrigger.EVENT, now.minus(DAY));
        return recent >= properties.maxRunsPerDay();
    }
}
