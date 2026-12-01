package com.bifos.assistant.task.application;

import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.TaskRepository;
import java.time.Instant;
import java.time.ZoneId;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** 발화기를 열기 전에 옛 반복 작업의 다음 예정 시각을 서비스 시간대에 맞춘다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class TaskZoneRealigner {

    private final TaskRepository tasks;
    private final TransactionTemplate transactions;
    private final ServiceTimeProperties serviceTime;


    void realign(Instant now) {
        ZoneId zone = serviceTime.zone();
        for (Long taskId : tasks.findIdsOutsideZone(zone.getId())) {
            try {
                transactions.executeWithoutResult(status -> realignOne(taskId, zone, now));
            } catch (RuntimeException ex) {
                log.warn("예약 작업을 서비스 시간대에 맞추지 못했다 taskId={}", taskId, ex);
            }
        }
    }


    private void realignOne(Long taskId, ZoneId zone, Instant now) {
        Task task = tasks.findByIdForUpdate(taskId).orElse(null);
        if (task == null || zone.getId().equals(task.timeZone())) {
            return;
        }
        Instant next = task.state() == TaskState.ACTIVE && task.type() == TriggerType.CRON
            ? TaskSchedule.nextAfter(TaskSchedule.parseCron(task.cronExpr()), zone, now)
            : task.nextFireAt();
        task.alignZone(zone, next);
    }
}
