package com.bifos.assistant.task.application;

import com.bifos.assistant.notification.application.QuietHoursService;
import com.bifos.assistant.proactive.check.application.port.CheckNotificationPolicy;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 매일 깨우기와 아침 브리핑이 만든 알림을 남길지와 미룰지 정한다. 조용한 시간인지는 {@link QuietHoursService} 에 묻는다. */
@Component
@RequiredArgsConstructor
public class ProactiveQuietHours implements CheckNotificationPolicy {

    private final QuietHoursService quietHours;
    private final ProactiveCheckGuard checks;
    private final TaskRepository tasks;


    @Override
    public boolean allows(AgentExecution origin) {
        return checks.checkOf(origin)
            .map(check -> check.trigger() != CheckTrigger.SCHEDULED || scheduleOf(check.userId(), check.agentId()).isPresent())
            .orElse(true);
    }


    @Override
    public boolean deferDelegatedQuestion(AgentExecution origin, Instant now) {
        return quietHours.quiet(origin.userId(), now) && sendsAfterQuiet(origin);
    }


    @Override
    public boolean sendsAfterQuiet(AgentExecution origin) {
        return checks.isBriefingTree(origin);
    }


    private Optional<Task> scheduleOf(Long userId, Long agentId) {
        return tasks.findByOwnerUserIdAndAgentIdAndKind(userId, agentId, TaskKind.CHECK)
            .filter(task -> !task.archived());
    }
}
