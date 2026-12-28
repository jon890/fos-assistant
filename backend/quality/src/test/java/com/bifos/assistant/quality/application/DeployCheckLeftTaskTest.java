package com.bifos.assistant.quality.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.artifact.application.ArtifactVaultFinder;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultService;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryForgetting;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.quality.application.dto.DeployCheckItems;
import com.bifos.assistant.quality.config.QualityProperties;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.quality.store.infra.EvalDatabase;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.task.application.dto.TaskDetail;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.user.domain.AppUser;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 서버가 다시 떠 끊긴 확인이 남긴 예약 작업을 발화하기 전에 치우는지 본다. */
class DeployCheckLeftTaskTest {

    private final EvalRunStore runs = mock(EvalRunStore.class);
    private final TaskService tasks = mock(TaskService.class);
    private final EvaluationUserService evaluationUsers = mock(EvaluationUserService.class);
    private final DeployCheckCleaner cleaner = new DeployCheckCleaner(mock(ChatService.class), mock(ArtifactVaultService.class),
        mock(ArtifactVaultFinder.class), mock(MemoryService.class), mock(MemoryCaptureService.class), mock(MemoryForgetting.class), evaluationUsers, runs,
        mock(EvalDatabase.class), mock(ConversationRepository.class), tasks, mock(DeployCheckRuns.class), LiveProperties.fixed(QualityProperties.class, new QualityProperties(Duration.ofMinutes(10),
            Duration.ofMillis(10), Duration.ofDays(30), "0 15 5 * * *", "classpath:quality/bundles/", null, Duration.ofMinutes(30))),
        Clock.systemUTC());


    @Test
    @DisplayName("끊긴 확인이 있으면 확인이 만든 예약 작업만 보관 처리한다")
    void archivesOnlyTheChecksTask() {
        QualityRun run = QualityRun.start(1L, QualityRunKind.DEPLOY_CHECK, QualityRunTrigger.ADMIN, Clock.systemUTC().instant());
        when(runs.findRunning(QualityRunKind.DEPLOY_CHECK)).thenReturn(List.of(run));
        when(evaluationUsers.find(1L)).thenReturn(Optional.of(AppUser.of("evaluation@quality.invalid", "평가 사용자", 1L, UserRole.MEMBER)));
        Task left = task(DeployCheckItems.TASK_TITLE);
        Task other = task("다른 작업");
        when(tasks.list(any())).thenReturn(List.of(new TaskDetail(left, null), new TaskDetail(other, null)));

        UUID leftId = left.publicId();
        UUID otherId = other.publicId();

        cleaner.cleanInterrupted();

        verify(tasks).archive(any(), eq(leftId));
        verify(tasks, never()).archive(any(), eq(otherId));
    }


    @Test
    @DisplayName("끊긴 확인이 없으면 예약 작업을 건드리지 않는다")
    void leavesTasksWithoutInterruptedCheck() {
        cleaner.cleanInterrupted();

        verifyNoInteractions(tasks);
    }


    @Test
    @DisplayName("서버가 뜰 때는 평가 DB 를 읽지 않고 평가 사용자의 확인 작업과 문항이 만든 작업을 모두 보관 처리하며, 한 사람이나 한 작업의 실패가 다음 것을 막지 않는다")
    void archivesAtStartWithoutEvalDb() {
        CurrentUser broken = new CurrentUser(1L, "a@quality.invalid", "평가 사용자", 1L, UserRole.MEMBER);
        CurrentUser next = new CurrentUser(2L, "b@quality.invalid", "평가 사용자", 2L, UserRole.MEMBER);
        when(evaluationUsers.all()).thenReturn(List.of(broken, next));
        Task left = task(DeployCheckItems.TASK_TITLE);
        Task other = task("매일 아침 7시");
        when(tasks.list(broken)).thenThrow(new IllegalStateException("읽지 못했다"));
        when(tasks.list(next)).thenReturn(List.of(new TaskDetail(left, null), new TaskDetail(other, null)));
        UUID leftId = left.publicId();
        UUID otherId = other.publicId();
        doThrow(new IllegalStateException("보관하지 못했다")).when(tasks).archive(next, leftId);

        cleaner.archiveLeftTasks();

        verify(tasks).archive(next, leftId);
        verify(tasks).archive(next, otherId);
        verifyNoInteractions(runs);
    }


    private static Task task(String title) {
        Task task = mock(Task.class);
        UUID publicId = UUID.randomUUID();
        when(task.publicId()).thenReturn(publicId);
        when(task.title()).thenReturn(title);
        return task;
    }
}
