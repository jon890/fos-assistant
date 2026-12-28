package com.bifos.assistant.task.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.notification.domain.Notification;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.infra.repository.NotificationRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlCase;
import com.bifos.assistant.testsupport.TogetherCalls;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

/** 한도로 건너뛴 알림의 하루 하나는 사용자 줄 잠금이 지킨다. 두 발화가 만나는 때를 고정하지 못해 매번 새 사용자로 되풀이한다. */
@BackendIntegrationTest
class QuotaSkipNoticeLockTest {

    private static final int ROUNDS = 40;

    @Autowired
    TaskRunFinisher finisher;

    @Autowired
    TaskRepository tasks;

    @Autowired
    TaskRunRepository runs;

    @Autowired
    NotificationRepository notifications;

    @Autowired
    AppUserRepository users;

    @Autowired
    Clock clock;


    @Test
    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @DisplayName("한 사용자의 두 발화가 동시에 한도로 건너뛰어도 알림은 하나다")
    void announcesOnceForSimultaneousSkips() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Long userId = users.save(AppUser.of("skip-" + UUID.randomUUID() + "@example.com", "사용자A", 1L, UserRole.MEMBER)).id();
            Instant resetsAt = clock.instant().plus(Duration.ofHours(1));
            Long first = runningRun(userId);
            Long second = runningRun(userId);

            TogetherCalls.outcomes(() -> finisher.finishQuotaSkipped(first, resetsAt), () -> finisher.finishQuotaSkipped(second, resetsAt));

            // finishQuotaSkipped 는 실패를 삼키므로 두 줄이 모두 닫혔는지 함께 본다
            assertThat(runs.findAllById(List.of(first, second))).as("%d 번째", round)
                .extracting(TaskRun::status).containsOnly(TaskRunStatus.SKIPPED);
            assertThat(notifications.findByUserIdOrderByCreatedAtDescIdDesc(userId, PageRequest.of(0, 10))).as("%d 번째", round)
                .extracting(Notification::kind).containsExactly(NotificationKind.TASK_SKIPPED);
        }
    }


    private Long runningRun(Long userId) {
        Instant now = clock.instant();
        Task task = Task.create(userId, 1L, "메일 정리", "광고 메일을 치워 줘", ConversationMode.NEW_PER_RUN, NotifyPolicy.ON_FAILURE);
        task.reschedule(TriggerType.CRON, "0 9 1 * *", null, now.plus(Duration.ofDays(30)));
        task.changeMissedPolicy(MissedPolicy.SKIP);
        Long taskId = tasks.save(task).id();
        TaskRun run = TaskRun.queued(taskId, userId, now, now);
        run.start(now);
        return runs.save(run).id();
    }
}
