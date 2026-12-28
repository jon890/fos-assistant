package com.bifos.assistant.task.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.application.ConversationPublicIdLookup;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.NoticeVoice;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class TaskNoticesBodyTest {

    private static final NoticeVoice CASUAL_JISU = new NoticeVoice(true, "지수");

    private final NotificationService notifications = mock(NotificationService.class);
    private final TaskNotices notices = new TaskNotices(notifications, mock(ConversationPublicIdLookup.class),
        mock(TaskRunRepository.class), Clock.fixed(Instant.parse("2026-12-27T01:00:00Z"), ZoneOffset.UTC));


    @Test
    @DisplayName("예약 작업 실패 알림의 서버 까닭 문장은 반말과 호칭을 따른다")
    void failedReasonIsSentence() {
        notices.announce(task(), run(TaskRunStatus.FAILED, TaskRunReason.DAILY_LIMIT));

        NoticeBody body = captured(NotificationKind.TASK_FAILED);
        assertThat(body.kind()).isEqualTo(NoticeBody.Kind.SENTENCE);
        assertThat(body.textFor(CASUAL_JISU)).isEqualTo("지수, 하루 실행 횟수를 다 썼어");
        assertThat(body.textFor(NoticeVoice.DEFAULT)).isEqualTo("하루 실행 횟수를 다 썼어요");
    }


    @Test
    @DisplayName("실패 알림 본문은 까닭 문장뿐이고 셸 사용 줄을 붙이지 않는다")
    void failedHasNoShellLine() {
        TaskRun run = run(TaskRunStatus.FAILED, TaskRunReason.FAILED);
        when(run.executionId()).thenReturn(42L);

        notices.announce(task(), run, null);

        NoticeBody body = captured(NotificationKind.TASK_FAILED);
        assertThat(body.textFor(NoticeVoice.DEFAULT)).isEqualTo("실행 중에 문제가 생겼어요");
    }


    @Test
    @DisplayName("성공 알림 본문은 모델이 답 끝에 쓴 요약 한 줄 그대로다")
    void succeededCarriesSummary() {
        Task task = task();
        when(task.notifyPolicy()).thenReturn(NotifyPolicy.ALWAYS);

        notices.announce(task, run(TaskRunStatus.SUCCEEDED, null), "새 채용 공고 3건, 마감 임박 1건");

        NoticeBody body = captured(NotificationKind.TASK_SUCCEEDED);
        assertThat(body.textFor(CASUAL_JISU)).isEqualTo("새 채용 공고 3건, 마감 임박 1건");
    }


    @Test
    @DisplayName("예약 작업 건너뜀 알림도 문장이라 존댓말 사용자에게는 「지수님, 」 을 붙인 존댓말로 간다")
    void skippedReasonIsSentence() {
        notices.announce(task(), run(TaskRunStatus.SKIPPED, TaskRunReason.BUSY));

        NoticeBody body = captured(NotificationKind.TASK_SKIPPED);
        assertThat(body.textFor(new NoticeVoice(false, "지수"))).isEqualTo("지수님, 다른 대화가 오래 돌고 있어 시작하지 못했어요");
    }


    @Test
    @DisplayName("요약 줄 없이 마친 성공 알림은 빈 본문이라 호칭만 있는 본문을 만들지 않는다")
    void succeededWithoutShellIsEmpty() {
        Task task = task();
        when(task.notifyPolicy()).thenReturn(NotifyPolicy.ALWAYS);

        notices.announce(task, run(TaskRunStatus.SUCCEEDED, null));

        NoticeBody body = captured(NotificationKind.TASK_SUCCEEDED);
        assertThat(body.kind()).isEqualTo(NoticeBody.Kind.EMPTY);
        assertThat(body.textFor(CASUAL_JISU)).isEmpty();
    }


    @Test
    @DisplayName("하루 한도로 건너뛴 알림의 하루는 판정할 때 본 한도로 세고, 그 한도가 이미 채워졌으면 알리지 않는다")
    void countsQuotaSkipByJudgedDay() {
        Instant now = Instant.parse("2026-12-27T01:00:00Z");
        Instant resetsAt = Instant.parse("2026-12-27T15:00:00Z");

        notices.announceQuotaSkip(task(), now);
        notices.announceQuotaSkip(task(), now.minusSeconds(1));

        verifyNoInteractions(notifications);
        notices.announceQuotaSkip(task(), resetsAt);
        ArgumentCaptor<UUID> cause = ArgumentCaptor.forClass(UUID.class);
        verify(notifications).notifyOnce(eq(1L), eq(NotificationKind.TASK_SKIPPED), any(), any(), any(), cause.capture());
        assertThat(cause.getValue())
            .isEqualTo(UUID.nameUUIDFromBytes(("shared-quota-skipped:" + resetsAt).getBytes(StandardCharsets.UTF_8)));
    }


    private NoticeBody captured(NotificationKind kind) {
        ArgumentCaptor<NoticeBody> body = ArgumentCaptor.forClass(NoticeBody.class);
        verify(notifications).notify(eq(1L), eq(kind), any(), body.capture(), any());
        return body.getValue();
    }


    private static Task task() {
        Task task = mock(Task.class);
        when(task.kind()).thenReturn(TaskKind.TURN);
        when(task.notifyPolicy()).thenReturn(NotifyPolicy.ON_FAILURE);
        when(task.ownerUserId()).thenReturn(1L);
        when(task.title()).thenReturn("아침 정리");
        when(task.publicId()).thenReturn(UUID.randomUUID());
        return task;
    }


    private static TaskRun run(TaskRunStatus status, TaskRunReason reason) {
        TaskRun run = mock(TaskRun.class);
        when(run.status()).thenReturn(status);
        when(run.reason()).thenReturn(reason);
        return run;
    }
}
