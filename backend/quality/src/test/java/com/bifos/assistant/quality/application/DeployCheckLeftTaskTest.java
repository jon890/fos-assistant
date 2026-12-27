package com.bifos.assistant.quality.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.usage.execution.application.ExecutionToolOutcomes;
import com.bifos.assistant.chat.conversation.application.service.EvaluationSessions;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultFinder;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultService;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryForgetting;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.quality.application.dto.DeployCheckItems;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.task.application.dto.TaskDetail;
import com.bifos.assistant.task.domain.Task;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 서버가 다시 떠 끊긴 확인이 남긴 예약 작업을 발화하기 전에 치우는지 본다. */
class DeployCheckLeftTaskTest {

    private final TaskService tasks = mock(TaskService.class);
    private final EvaluationUserService evaluationUsers = mock(EvaluationUserService.class);
    private final DeployCheckCleaner cleaner = new DeployCheckCleaner(mock(ChatService.class), mock(ArtifactVaultService.class),
        mock(ArtifactVaultFinder.class), mock(MemoryService.class), mock(MemoryCaptureService.class), mock(MemoryForgetting.class), evaluationUsers,
        tasks, mock(EvaluationSessions.class), mock(ExecutionToolOutcomes.class));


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
    }


    private static Task task(String title) {
        Task task = mock(Task.class);
        UUID publicId = UUID.randomUUID();
        when(task.publicId()).thenReturn(publicId);
        when(task.title()).thenReturn(title);
        return task;
    }
}
