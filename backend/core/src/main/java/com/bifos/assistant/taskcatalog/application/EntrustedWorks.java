package com.bifos.assistant.taskcatalog.application;

import com.bifos.assistant.finishedwork.application.FinishedWorkService;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext.Entrusted;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext.Facts;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.contract.agent.WorkTreeItem;
import com.bifos.assistant.shared.contract.chat.FinishedItem;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.task.application.dto.TaskDetail;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.worktree.application.WorkTreeService;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 비서 제안이 다시 내지 않을 이미 맡긴 일과 최근 끝난 일의 제목을 모은다(docs/features/proactive/custom-suggestion/design.md 의 「입력」).
 *
 * <p>갈래마다 따로 읽어 하나를 읽지 못해도 나머지는 준다. 읽지 못한 갈래는 없는 것과 나눠 알린다. 같은 일인지는 모델이 정하고 여기서는 제목을 견주지 않는다. 모두 요청자
 * 본인의 기록만 읽는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class EntrustedWorks {

    private final WorkTreeService workTree;
    private final ResumeCards resumeCards;
    private final FollowUpService followUps;
    private final TaskService tasks;
    private final FinishedWorkService finishedWork;


    /** 진행 중인 일, 사람을 기다리는 일, 열린 할 일, 예약 작업의 제목이다. */
    Entrusted of(CurrentUser user) {
        return new Entrusted(
            read("진행 중인 일", user, () -> workTree.of(user).running().stream().map(EntrustedWorks::title).toList()),
            read("사람을 기다리는 일", user, () -> resumeCards.names(user)),
            read("열린 할 일", user, () -> followUps.openAndProposedOf(user.id()).stream()
                .filter(followUp -> followUp.status() == FollowUpStatus.OPEN)
                .map(FollowUpSnapshot::title)
                .toList()),
            read("예약 작업", user, () -> tasks.list(user).stream().map(TaskDetail::task).map(EntrustedWorks::title).toList()));
    }


    /** 지난 7일에 끝난 일의 제목이다. */
    Facts<String> finished(CurrentUser user) {
        return read("끝난 일", user, () -> finishedWork.list(user, null).items().stream()
            .map(FinishedItem::title)
            .filter(Objects::nonNull)
            .toList());
    }


    /** 진행 중인 일의 제목이다. 맡긴 일 카드에 제목이 없으면 화면처럼 맡은 에이전트 이름으로 만든다. */
    private static String title(WorkTreeItem item) {
        if (item.title() != null) {
            return item.title();
        }
        return item.agent() != null && item.agent().name() != null ? item.agent().name() + "에게 맡긴 일" : "맡긴 일";
    }


    /** 예약 작업의 제목이다. 풀지 못한 제목이 있으면 이미 예약한 일인지 알 수 없어 그 갈래를 읽지 못한 것으로 둔다. */
    private static String title(Task task) {
        if (Task.UNREADABLE_CONTENT.equals(task.title())) {
            throw new IllegalStateException("a scheduled task title is unreadable");
        }
        return task.state() == TaskState.PAUSED ? task.title() + " (멈춤)" : task.title();
    }


    private static Facts<String> read(String section, CurrentUser user, Supplier<List<String>> source) {
        try {
            return Facts.of(source.get());
        } catch (RuntimeException ex) {
            log.warn("비서 제안 입력의 {} 구역을 읽지 못했다 userId={}", section, user.id(), ex);
            return Facts.unread();
        }
    }
}
