package com.bifos.assistant.taskcatalog.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.finishedwork.application.FinishedWorkService;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext.Entrusted;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext.Facts;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.contract.agent.WorkTreeView;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.task.application.dto.TaskDetail;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.worktree.application.WorkTreeService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 이미 맡긴 일의 갈래를 읽지 못했을 때를 본다(docs/features/proactive/custom-suggestion/design.md 의 「실패 처리」). 값은 합성이다. */
class EntrustedWorksTest {

    private final WorkTreeService workTree = mock(WorkTreeService.class);
    private final ResumeCards resumeCards = mock(ResumeCards.class);
    private final FollowUpService followUps = mock(FollowUpService.class);
    private final TaskService tasks = mock(TaskService.class);
    private final FinishedWorkService finishedWork = mock(FinishedWorkService.class);
    private final DelegatedWorkNames names = mock(DelegatedWorkNames.class);
    private final CurrentUser user = new CurrentUser(7L, "work@example.com", "사용자A", 1L, UserRole.MEMBER);
    private final EntrustedWorks works = new EntrustedWorks(workTree, resumeCards, followUps, tasks, finishedWork, names,
        new ServiceTimeProperties("Asia/Seoul"));


    @BeforeEach
    void setUp() {
        when(workTree.of(user)).thenReturn(new WorkTreeView(List.of(), List.of()));
        when(resumeCards.names(user)).thenReturn(List.of("두유 주문"));
        when(followUps.openAndProposedOf(7L)).thenReturn(List.of());
        when(tasks.list(user)).thenReturn(List.of());
    }


    @Test
    @DisplayName("한 갈래를 읽지 못하면 그 갈래만 읽지 못한 것이고, 비어 있는 갈래는 없는 것으로 남는다")
    void marksOnlyFailedBranch() {
        assertThat(works.of(user)).isEqualTo(new Entrusted(Facts.none(), Facts.of(List.of("두유 주문")), Facts.none(), Facts.none()));

        when(workTree.of(user)).thenThrow(new IllegalStateException("board"));
        assertThat(works.of(user)).isEqualTo(new Entrusted(Facts.unread(), Facts.of(List.of("두유 주문")), Facts.none(), Facts.none()));

        when(resumeCards.names(user)).thenThrow(new IllegalStateException("stops"));
        when(followUps.openAndProposedOf(7L)).thenThrow(new IllegalStateException("todos"));
        when(tasks.list(user)).thenThrow(new IllegalStateException("tasks"));
        assertThat(works.of(user)).isEqualTo(new Entrusted(Facts.unread(), Facts.unread(), Facts.unread(), Facts.unread()));
    }


    @Test
    @DisplayName("풀지 못한 예약 작업 제목이 하나라도 있으면 예약 작업 갈래는 읽지 못한 것이다")
    void treatsUnreadableTitleAsUnread() {
        Task task = mock(Task.class);
        when(task.title()).thenReturn(Task.UNREADABLE_CONTENT);
        doReturn(List.of(new TaskDetail(task, null))).when(tasks).list(user);

        assertThat(works.of(user).schedules()).isEqualTo(Facts.unread());
    }


    @Test
    @DisplayName("켜진 아침 브리핑을 읽지 못하면 예약 작업 갈래는 없는 것이 아니라 읽지 못한 것이다")
    void treatsUnreadBriefingAsUnread() {
        when(tasks.activeBriefing(user)).thenThrow(new IllegalStateException("briefing"));

        assertThat(works.of(user).schedules()).isEqualTo(Facts.unread());
    }


    @Test
    @DisplayName("끝난 일을 읽지 못하면 없는 것과 나눠 알린다")
    void marksUnreadFinishedWorks() {
        when(finishedWork.between(user, LocalDate.of(2026, 10, 3), LocalDate.of(2026, 11, 2))).thenThrow(new IllegalStateException("finished"));

        assertThat(works.finished(user, Instant.parse("2026-11-02T00:00:00Z"))).isEqualTo(Facts.unread());
    }
}
