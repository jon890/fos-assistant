package com.bifos.assistant.task.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.application.TypedMessages;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskRequestText;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.task.application.dto.TaskDetail;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TaskAgentLookupTest {

    private static final UUID TASK = UUID.randomUUID();
    private final CurrentUser user = new CurrentUser(1L, "owner@example.com", "주인", 1L, UserRole.MEMBER);
    private final TaskService service = mock(TaskService.class);
    private final TypedMessages typed = mock(TypedMessages.class);
    private final TaskAgentLookup lookup = new TaskAgentLookup(new ServiceTimeProperties("Asia/Seoul"), mock(TaskRepository.class), service, typed);


    @Test
    @DisplayName("보통 작업을 읽을 때는 근거로 삼은 메시지를 찾지 않고 부탁도 싣지 않는다")
    void readsNoMessagesForPlainTask() {
        stored(TaskKind.TURN);

        assertThat(lookup.read(user, TASK).task().item().request()).isNull();
        verify(typed, never()).originals(anyLong(), any());
    }


    @Test
    @DisplayName("지켜보기를 읽을 때는 저장한 부탁을 싣는다")
    void readsRequestForWatch() {
        stored(TaskKind.WATCH);
        when(typed.originals(1L, Set.of(7L))).thenReturn(new TreeMap<>(Map.of(7L, "값이 내리면 알려 줘")));

        assertThat(lookup.read(user, TASK).task().item().request()).containsExactly(TaskRequestText.of(7L, "값이 내리면 알려 줘"));
    }


    private void stored(TaskKind kind) {
        Task task = mock(Task.class);
        when(task.publicId()).thenReturn(TASK);
        when(task.kind()).thenReturn(kind);
        when(task.title()).thenReturn("아침 정리");
        when(task.instruction()).thenReturn("정리해 줘");
        when(task.state()).thenReturn(TaskState.ACTIVE);
        when(task.type()).thenReturn(TriggerType.CRON);
        when(task.notifyPolicy()).thenReturn(NotifyPolicy.ALWAYS);
        when(task.createdAt()).thenReturn(Instant.EPOCH);
        when(task.requestMessageIds()).thenReturn(List.of(7L));
        when(service.get(user, TASK)).thenReturn(new TaskDetail(task, null));
    }
}
