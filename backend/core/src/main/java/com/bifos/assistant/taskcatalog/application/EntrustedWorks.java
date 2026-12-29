package com.bifos.assistant.taskcatalog.application;

import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.handoff.application.StoppedWorkReads;
import com.bifos.assistant.connector.handoff.application.dto.StopActionState;
import com.bifos.assistant.finishedwork.application.service.FinishedWorkService;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.proactive.check.suggest.application.TaskSuggestResults;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext.Entrusted;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext.Facts;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.contract.agent.WorkTreeItem;
import com.bifos.assistant.shared.contract.chat.FinishedItem;
import com.bifos.assistant.shared.contract.chat.FinishedKindView;
import com.bifos.assistant.shared.contract.chat.FinishedMember;
import com.bifos.assistant.shared.contract.common.AgentLabelView;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.task.application.dto.TaskDetail;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.worktree.application.WorkTreeService;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 비서 제안이 다시 내지 않을 이미 맡긴 일과 최근 끝난 일을 모은다(docs/features/proactive/custom-suggestion/design.md 의 「입력」).
 *
 * <p>갈래마다 따로 읽어 하나를 읽지 못해도 나머지는 준다. 읽지 못한 갈래는 없는 것과 나눠 알린다. 같은 일인지는 모델이 정하고 여기서는 제목을 견주지 않는다. 모두 요청자
 * 본인의 기록만 읽는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class EntrustedWorks {

    /** 켜진 아침 브리핑이 하는 일이다. 제목만으로는 무엇을 하는 예약인지 알 수 없어 함께 준다. */
    static final String BRIEFING_WORK = "아침마다 연결한 서비스(일정, 할 일, 메일 등)에서 오늘 볼 것을 모아 알린다";

    /** 승인 하나인 끝난 일 줄의 열쇠 앞머리다. 뒤에 승인 줄의 공개 번호가 붙는다. */
    private static final String APPROVAL = "approval:";

    private final WorkTreeService workTree;
    private final ResumeCards resumeCards;
    private final FollowUpService followUps;
    private final TaskService tasks;
    private final FinishedWorkService finishedWork;
    private final StoppedWorkReads actions;
    private final DelegatedWorkNames names;
    private final ServiceTimeProperties serviceTime;


    /** 진행 중인 일, 사람을 기다리는 일, 열린 할 일, 예약 작업의 제목이다. 켜진 아침 브리핑도 예약 작업에 든다. */
    Entrusted of(CurrentUser user) {
        return new Entrusted(
            read("진행 중인 일", user, () -> workTree.of(user).running().stream().map(item -> title(user, item)).toList()),
            read("사람을 기다리는 일", user, () -> resumeCards.names(user)),
            read("열린 할 일", user, () -> followUps.openAndProposedOf(user.id()).stream()
                .filter(followUp -> followUp.status() == FollowUpStatus.OPEN)
                .map(FollowUpSnapshot::title)
                .toList()),
            read("예약 작업", user, () -> Stream.concat(
                tasks.list(user).stream().filter(detail -> !detail.ended()).map(TaskDetail::task).filter(task -> !fired(task)).map(EntrustedWorks::title),
                tasks.activeBriefing(user).stream().map(briefing -> title(briefing) + ": " + BRIEFING_WORK)).toList()));
    }


    /** 지난 부탁과 같은 기간에 끝난 일이다. 최근 것부터이고 끝난 날과, 이루지 못했으면 그 결과를 붙인다. */
    Facts<String> finished(CurrentUser user, Instant now) {
        ZoneId zone = serviceTime.zone();
        LocalDate firstDay = LocalDate.ofInstant(now.minus(RepeatAskFacts.WINDOW), zone);
        return read("끝난 일", user, () -> {
            // 이름을 줄마다 따로 찾으므로 먼저 자른다. 한 줄을 더 남겨 입력이 넘친 것을 알린다.
            List<FinishedItem> items = finishedWork.between(user, firstDay, LocalDate.ofInstant(now, zone)).view().items().stream()
                .limit(TaskSuggestResults.TITLES_MAX + 1L)
                .toList();
            Map<UUID, StopActionState> approvals = states(user, items);
            Set<UUID> expired = expired(approvals.values());
            return items.stream().map(item -> title(user, item, approvals) + " (" + item.day() + outcome(item, expired) + ")").toList();
        });
    }


    /** 끝난 승인 줄마다의 지금 상태다. 무엇을 하려던 승인인지와 기한이 지났는지를 여기서 읽는다. */
    private Map<UUID, StopActionState> states(CurrentUser user, List<FinishedItem> items) {
        List<UUID> ids = items.stream().flatMap(item -> approvals(item).stream()).toList();
        return actions.states(user.id(), ids).stream()
            .collect(Collectors.toMap(StopActionState::publicId, Function.identity(), (first, second) -> first));
    }


    /** 사람이 답하지 않아 기한이 지난 승인의 공개 번호다. 완료한 일은 거절한 줄과 기한이 지난 줄을 모두 그만둠으로 준다. */
    private static Set<UUID> expired(Collection<StopActionState> approvals) {
        return approvals.stream()
            .filter(action -> action.status() == ActionStatus.EXPIRED)
            .map(StopActionState::publicId)
            .collect(Collectors.toSet());
    }


    /** 그 줄에 든 승인의 공개 번호다. 승인 줄이 아니면 비어 있다. */
    private static List<UUID> approvals(FinishedItem item) {
        return item.key().startsWith(APPROVAL) ? List.of(UUID.fromString(item.key().substring(APPROVAL.length())))
            : item.detail().members().stream().map(FinishedMember::actionId).toList();
    }


    /**
     * 끝난 일의 제목이다. 맡긴 일은 줄의 제목을 쓰지 않고 일의 이름을 다시 찾는다. 줄의 제목은 지운 대화의 일에도 있지만 지운 대화의 글은 모델에 주지 않는다. 승인 줄의 제목은
     * 도구 이름(「메일 보내기」)뿐이라 어떤 부탁이었는지 모르므로, 그 일을 연 질문의 첫 줄을 붙인다.
     */
    private String title(CurrentUser user, FinishedItem item, Map<UUID, StopActionState> approvals) {
        if (item.kind() == FinishedKindView.TASK) {
            return names.of(user.id(), item.key()).orElseGet(() -> agentTitle(item.agent()));
        }
        return approvals(item).stream()
            .map(approvals::get)
            .filter(action -> action != null && action.originExecutionId() != null)
            .findFirst()
            .flatMap(action -> names.question(user.id(), action.originExecutionId()))
            .map(question -> item.title() + ": " + question)
            .orElse(item.title());
    }


    private static String outcome(FinishedItem item, Set<UUID> expired) {
        return switch (item.state()) {
            case DONE -> "";
            case FAILED -> ", 실패";
            case DROPPED -> dropped(approvals(item), expired);
            case UNKNOWN -> ", 결과 모름";
        };
    }


    /** 사용자가 접은 일과 승인 기한이 지난 일을 나눈다. 기한이 지난 일은 사용자가 접은 것이 아니라 다시 권할 수 있다. */
    private static String dropped(List<UUID> approvals, Set<UUID> expired) {
        if (approvals.stream().noneMatch(expired::contains)) {
            return ", 그만둠";
        }
        return expired.containsAll(approvals) ? ", 기한 지남" : ", 일부 그만둠, 일부 기한 지남";
    }


    /** 진행 중인 일의 제목이다. 맡긴 일 카드에 제목이 없으면 그 일을 연 질문의 첫 줄을 쓴다. */
    private String title(CurrentUser user, WorkTreeItem item) {
        return item.title() != null ? item.title() : names.of(user.id(), item.key()).orElseGet(() -> agentTitle(item.agent()));
    }


    /** 이름도 질문도 찾지 못한 맡긴 일이다. 화면처럼 맡은 에이전트 이름으로 만든다. */
    private static String agentTitle(AgentLabelView agent) {
        return agent != null && agent.name() != null ? agent.name() + "에게 맡긴 일" : "맡긴 일";
    }


    /** 이미 발화한 한 번짜리 작업인가. 지울 때까지 켜진 채 남지만 앞으로 할 일이 아니라, 넣으면 비슷한 제안을 계속 막는다. */
    private static boolean fired(Task task) {
        return task.type() == TriggerType.ONCE && task.state() == TaskState.ACTIVE && task.nextFireAt() == null;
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
