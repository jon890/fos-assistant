package com.bifos.assistant.task.application;

import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.proactive.check.application.port.CheckNotificationPolicy;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.infra.TaskRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 매일 깨우기와 아침 브리핑이 조용한 시간에 만든 알림을 억제한다. 조용한 시간의 값은 {@link #quiet} 가 갖는다. */
@Component
@RequiredArgsConstructor
public class ProactiveQuietHours implements CheckNotificationPolicy {

    private static final LocalTime QUIET_START = LocalTime.of(22, 0);
    private static final LocalTime QUIET_END = LocalTime.of(7, 0);

    private final ServiceTimeProperties serviceTime;
    private final ProactiveCheckGuard checks;
    private final TaskRepository tasks;


    @Override
    public boolean allows(AgentExecution origin, Instant now) {
        return checks.checkOf(origin)
            .map(check -> {
                if (check.trigger() == CheckTrigger.BRIEFING) {
                    return !quiet(now);
                }
                if (check.trigger() != CheckTrigger.SCHEDULED) {
                    return true;
                }
                return scheduleOf(check.userId(), check.agentId())
                    .isPresent() && !quiet(now);
            })
            .orElse(true);
    }


    @Override
    public boolean deferDelegatedQuestion(AgentExecution origin, Instant now) {
        return quiet(now) && checks.isBriefingTree(origin);
    }


    @Override
    public boolean briefingPushAllowed(Long userId, Instant now) {
        return !quiet(now);
    }


    @Override
    public Instant unattendedNoticeAt(Instant now) {
        if (!quiet(now)) {
            return now;
        }
        ZonedDateTime local = now.atZone(serviceTime.zone());
        // 07시 전이면 오늘 07시, 22시 뒤면 내일 07시다
        LocalDate day = local.toLocalTime().isBefore(QUIET_END) ? local.toLocalDate() : local.toLocalDate().plusDays(1);
        return day.atTime(QUIET_END).atZone(serviceTime.zone()).toInstant();
    }


    private Optional<Task> scheduleOf(Long userId, Long agentId) {
        return tasks.findByOwnerUserIdAndAgentIdAndKind(userId, agentId, TaskKind.CHECK)
            .filter(task -> !task.archived());
    }


    /** 서비스 시간대의 22시부터 07시 전까지면 참이다. 사건 감지의 알림 미루기(ADR-20261105 / event-watch)도 같은 시간을 쓴다. */
    public boolean quiet(Instant now) {
        LocalTime localTime = now.atZone(serviceTime.zone()).toLocalTime();
        return localTime.isBefore(QUIET_END) || !localTime.isBefore(QUIET_START);
    }
}
