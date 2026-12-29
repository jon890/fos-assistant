package com.bifos.assistant.taskcatalog.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.handoff.application.StoppedWorkReads;
import com.bifos.assistant.connector.handoff.application.dto.StopActionState;
import com.bifos.assistant.finishedwork.application.service.FinishedWorkService;
import com.bifos.assistant.finishedwork.application.dto.FinishedRange;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.proactive.check.suggest.application.TaskSuggestResults;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext.Entrusted;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext.Facts;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.contract.agent.WorkTreeView;
import com.bifos.assistant.shared.contract.chat.FinishedDetail;
import com.bifos.assistant.shared.contract.chat.FinishedItem;
import com.bifos.assistant.shared.contract.chat.FinishedKindView;
import com.bifos.assistant.shared.contract.chat.FinishedMember;
import com.bifos.assistant.shared.contract.chat.FinishedStateView;
import com.bifos.assistant.shared.contract.chat.FinishedWorkView;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.task.application.dto.TaskDetail;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.worktree.application.WorkTreeService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 이미 맡긴 일의 갈래를 읽지 못했을 때를 본다(docs/features/proactive/custom-suggestion/design.md 의 「실패 처리」). 값은 합성이다. */
class EntrustedWorksTest {

    private static final Instant NOW = Instant.parse("2026-11-02T00:00:00Z");
    private static final LocalDate FIRST_DAY = LocalDate.of(2026, 10, 3);
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 2);

    private final WorkTreeService workTree = mock(WorkTreeService.class);
    private final ResumeCards resumeCards = mock(ResumeCards.class);
    private final FollowUpService followUps = mock(FollowUpService.class);
    private final TaskService tasks = mock(TaskService.class);
    private final FinishedWorkService finishedWork = mock(FinishedWorkService.class);
    private final StoppedWorkReads actions = mock(StoppedWorkReads.class);
    private final DelegatedWorkNames names = mock(DelegatedWorkNames.class);
    private final CurrentUser user = new CurrentUser(7L, "work@example.com", "사용자A", 1L, UserRole.MEMBER);
    private final EntrustedWorks works = new EntrustedWorks(workTree, resumeCards, followUps, tasks, finishedWork, actions, names,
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
    @DisplayName("이미 발화한 한 번짜리 작업은 예약 작업에서 빠지고, 발화 전인 한 번짜리 작업과 멈춘 작업, 반복 작업은 남는다")
    void leavesOutFiredOnceTask() {
        List<TaskDetail> listed = List.of(
            scheduled("보험 갱신 알림", TriggerType.ONCE, TaskState.ACTIVE, null),
            scheduled("치과 예약 알림", TriggerType.ONCE, TaskState.ACTIVE, NOW.plusSeconds(3600)),
            scheduled("세차 알림", TriggerType.ONCE, TaskState.PAUSED, null),
            scheduled("주간 날씨", TriggerType.CRON, TaskState.ACTIVE, NOW.plusSeconds(7200)));
        doReturn(listed).when(tasks).list(user);

        assertThat(works.of(user).schedules()).isEqualTo(Facts.of(List.of("치과 예약 알림", "세차 알림 (멈춤)", "주간 날씨")));
    }


    @Test
    @DisplayName("종료일까지 다 돈 작업은 켜졌든 멈췄든 예약 작업에서 빠진다")
    void leavesOutEndedTask() {
        TaskDetail active = scheduled("감기약 먹기", TriggerType.CRON, TaskState.ACTIVE, null);
        TaskDetail paused = scheduled("물 주기", TriggerType.CRON, TaskState.PAUSED, NOW.minusSeconds(3600));
        TaskDetail running = scheduled("주간 날씨", TriggerType.CRON, TaskState.ACTIVE, NOW.plusSeconds(7200));
        doReturn(List.of(ended(active), ended(paused), running)).when(tasks).list(user);

        assertThat(works.of(user).schedules()).isEqualTo(Facts.of(List.of("주간 날씨")));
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
        when(finishedWork.between(user, FIRST_DAY, TODAY)).thenThrow(new IllegalStateException("finished"));

        assertThat(works.finished(user, NOW)).isEqualTo(Facts.unread());
    }


    @Test
    @DisplayName("그만둠으로 끝난 승인 가운데 기한이 지난 것은 기한 지남으로 적고, 거절한 것만 그만둠이다. 묶음에 둘이 섞이면 둘 다 적는다")
    void separatesExpiredFromRejected() {
        UUID rejected = UUID.randomUUID();
        UUID expired = UUID.randomUUID();
        when(actions.states(7L, List.of(rejected, expired, rejected, expired, expired)))
            .thenReturn(List.of(state(rejected, ActionStatus.REJECTED), state(expired, ActionStatus.EXPIRED)));
        finish(List.of(
            item("approval:" + rejected, FinishedKindView.APPROVAL, FinishedStateView.DROPPED, "메일 보내기"),
            item("approval:" + expired, FinishedKindView.APPROVAL, FinishedStateView.DROPPED, "필터 주문하기"),
            item("approvals:" + rejected, FinishedKindView.APPROVAL, FinishedStateView.DROPPED, "일정 넣기", rejected, expired),
            item("approvals:" + expired, FinishedKindView.APPROVAL, FinishedStateView.DROPPED, "파일 올리기", expired),
            item("follow-up:" + UUID.randomUUID(), FinishedKindView.FOLLOW_UP, FinishedStateView.DROPPED, "세탁소 들르기")));

        assertThat(works.finished(user, NOW)).isEqualTo(Facts.of(List.of(
            "메일 보내기 (2026-11-01, 그만둠)",
            "필터 주문하기 (2026-11-01, 기한 지남)",
            "일정 넣기 (2026-11-01, 일부 그만둠, 일부 기한 지남)",
            "파일 올리기 (2026-11-01, 기한 지남)",
            "세탁소 들르기 (2026-11-01, 그만둠)")));
    }


    @Test
    @DisplayName("승인 줄은 도구 이름 뒤에 그 일을 연 부탁의 첫 줄을 붙인다. 부탁을 찾지 못하면 도구 이름만 있다")
    void namesApprovalByItsQuestion() {
        UUID rejected = UUID.randomUUID();
        UUID sent = UUID.randomUUID();
        UUID deleted = UUID.randomUUID();
        when(actions.states(7L, List.of(rejected, sent, deleted))).thenReturn(List.of(state(rejected, 31L, ActionStatus.REJECTED),
            state(sent, 32L, ActionStatus.SUCCEEDED), state(deleted, 33L, ActionStatus.REJECTED)));
        when(names.question(7L, 31L)).thenReturn(Optional.of("피아노 학원에 상담 메일 보내 줘"));
        when(names.question(7L, 32L)).thenReturn(Optional.of("세탁소에 문의 메일 보내 줘"));
        when(names.question(7L, 33L)).thenReturn(Optional.empty());
        finish(List.of(
            item("approval:" + rejected, FinishedKindView.APPROVAL, FinishedStateView.DROPPED, "메일 보내기"),
            item("approvals:" + sent, FinishedKindView.APPROVAL, FinishedStateView.DONE, "메일 보내기", sent),
            item("approval:" + deleted, FinishedKindView.APPROVAL, FinishedStateView.DROPPED, "메일 보내기")));

        assertThat(works.finished(user, NOW)).isEqualTo(Facts.of(List.of(
            "메일 보내기: 피아노 학원에 상담 메일 보내 줘 (2026-11-01, 그만둠)",
            "메일 보내기: 세탁소에 문의 메일 보내 줘 (2026-11-01)",
            "메일 보내기 (2026-11-01, 그만둠)")));
    }


    @Test
    @DisplayName("끝난 일이 줄 상한을 넘으면 먼저 자르고 이름을 찾는다. 넘친 것을 알리도록 한 줄만 더 남긴다")
    void cutsBeforeLookingUpNames() {
        int kept = TaskSuggestResults.TITLES_MAX + 1;
        when(names.of(any(), anyString())).thenReturn(Optional.of("숙소 검색"));
        finish(IntStream.range(0, kept + 50)
            .mapToObj(number -> item("task:" + number, FinishedKindView.TASK, FinishedStateView.DONE, null))
            .toList());

        assertThat(works.finished(user, NOW).items()).hasSize(kept);
        verify(names, times(kept)).of(any(), anyString());
    }


    private static TaskDetail scheduled(String title, TriggerType type, TaskState state, Instant nextFireAt) {
        Task task = mock(Task.class);
        when(task.title()).thenReturn(title);
        when(task.type()).thenReturn(type);
        when(task.state()).thenReturn(state);
        when(task.nextFireAt()).thenReturn(nextFireAt);
        return new TaskDetail(task, null);
    }


    private static TaskDetail ended(TaskDetail detail) {
        return new TaskDetail(detail.task(), null, null, null, true);
    }


    private void finish(List<FinishedItem> items) {
        when(finishedWork.between(user, FIRST_DAY, TODAY))
            .thenReturn(new FinishedRange(new FinishedWorkView(TODAY, FIRST_DAY, TODAY, false, items), Map.of()));
    }


    private static FinishedItem item(String key, FinishedKindView kind, FinishedStateView state, String title, UUID... members) {
        List<FinishedMember> inside = Stream.of(members).map(id -> new FinishedMember(id, state, null)).toList();
        return new FinishedItem(key, kind, state, NOW.minusSeconds(86400), LocalDate.of(2026, 11, 1), title, null,
            new FinishedDetail(null, null, null, null, null, null, List.of(), inside), null, List.of());
    }


    private static StopActionState state(UUID id, ActionStatus status) {
        return state(id, null, status);
    }


    private static StopActionState state(UUID id, Long originExecutionId, ActionStatus status) {
        return new StopActionState(id, null, originExecutionId, status, null, null, null, null, null, null);
    }
}
