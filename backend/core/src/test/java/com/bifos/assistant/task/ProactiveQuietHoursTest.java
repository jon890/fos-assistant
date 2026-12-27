package com.bifos.assistant.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.notification.application.QuietHoursService;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.task.application.ProactiveQuietHours;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ProactiveQuietHoursTest {

    private static final Instant NOW = Instant.parse("2026-10-05T14:00:00Z");

    private final QuietHoursService quietHours = mock(QuietHoursService.class);
    private final ProactiveCheckGuard checks = mock(ProactiveCheckGuard.class);
    private final TaskRepository tasks = mock(TaskRepository.class);
    private final AgentExecution origin = mock(AgentExecution.class);
    private final ProactiveCheck scheduled = mock(ProactiveCheck.class);
    private final Task schedule = mock(Task.class);


    @Test
    @DisplayName("매일 깨우기와 브리핑이 만든 승인 요청은 조용한 시간에도 알림을 남긴다. 기기로 보낼지는 보내기 직전에 정한다")
    void keepsApprovalNoticesDuringQuietHours() {
        when(quietHours.quiet(any(), any())).thenReturn(true);
        check(CheckTrigger.BRIEFING);
        assertThat(policy().allows(origin)).as("브리핑").isTrue();

        check(CheckTrigger.SCHEDULED);
        when(tasks.findByOwnerUserIdAndAgentIdAndKind(101L, 201L, TaskKind.CHECK)).thenReturn(Optional.of(schedule));
        assertThat(policy().allows(origin)).as("매일 깨우기").isTrue();
    }


    @Test
    @DisplayName("수동 점검과 점검 밖 실행의 승인 요청은 알림을 남긴다")
    void allowsManualAndNonCheckOrigins() {
        check(CheckTrigger.MANUAL);
        assertThat(policy().allows(origin)).isTrue();

        when(checks.checkOf(origin)).thenReturn(Optional.empty());
        assertThat(policy().allows(origin)).isTrue();
    }


    @Test
    @DisplayName("매일 깨우기를 끈 사용자의 예약 점검은 승인 알림을 남기지 않는다")
    void suppressesWhenOwnersScheduleIsMissing() {
        check(CheckTrigger.SCHEDULED);
        when(tasks.findByOwnerUserIdAndAgentIdAndKind(101L, 201L, TaskKind.CHECK)).thenReturn(Optional.empty());

        assertThat(policy().allows(origin)).isFalse();
        verify(tasks).findByOwnerUserIdAndAgentIdAndKind(101L, 201L, TaskKind.CHECK);
    }


    @Test
    @DisplayName("브리핑이 맡긴 일의 질문만 그 사용자의 조용한 시간에 미룬다")
    void defersOnlyBriefingQuestionsInTheUsersQuietHours() {
        when(origin.userId()).thenReturn(101L);
        when(checks.isBriefingTree(origin)).thenReturn(true);
        assertThat(policy().deferDelegatedQuestion(origin, NOW)).as("조용한 시간이 아니다").isFalse();

        when(quietHours.quiet(101L, NOW)).thenReturn(true);
        assertThat(policy().deferDelegatedQuestion(origin, NOW)).isTrue();

        when(checks.isBriefingTree(origin)).thenReturn(false);
        assertThat(policy().deferDelegatedQuestion(origin, NOW)).as("사람이 시킨 일").isFalse();
    }


    private void check(CheckTrigger trigger) {
        when(checks.checkOf(origin)).thenReturn(Optional.of(scheduled));
        when(scheduled.trigger()).thenReturn(trigger);
        when(scheduled.userId()).thenReturn(101L);
        when(scheduled.agentId()).thenReturn(201L);
    }


    private ProactiveQuietHours policy() {
        return new ProactiveQuietHours(quietHours, checks, tasks);
    }
}
