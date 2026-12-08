package com.bifos.assistant.task.application;

import com.bifos.assistant.chat.conversation.application.ConversationPublicIdLookup;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.task.application.port.EvaluationNoticeClock;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 끝난 발화를 작업 주인에게 알린다.
 *
 * <p>무엇을 언제 알리는지는 {@code docs/features/proactive/schedule/flow.md} 의 「알림(예약 작업)」 이, 제목과 까닭 한 줄과 누르면 가는 곳은 이 클래스가 갖는다.
 * 완료와 실패는 작업의 알림 설정을 따른다. 별도 셸 사용 알림은 조용한 시간을 따른다. 두 알림 모두 발화의 상태를 바꾸는 트랜잭션 안에서 만든다.
 */
@Component
@RequiredArgsConstructor
public class TaskNotices {

    /** 알릴 까닭과 그 한 줄이다. 화면 문구라 오류 코드와 내부 원인은 넣지 않는다. 여기 없는 까닭은 알리지 않는다. */
    private static final Map<TaskRunReason, NoticeBody> REASON_LINES = Map.of(
        TaskRunReason.BUSY, NoticeBody.sentence("다른 대화가 오래 돌고 있어 시작하지 못했어요", "다른 대화가 오래 돌고 있어 시작하지 못했어"),
        TaskRunReason.DAILY_LIMIT, NoticeBody.sentence("하루 실행 횟수를 다 썼어요", "하루 실행 횟수를 다 썼어"),
        TaskRunReason.AGENT_UNAVAILABLE,
        NoticeBody.sentence("에이전트를 쓸 수 없어요. 작업의 에이전트를 확인해 주세요", "에이전트를 쓸 수 없어. 작업의 에이전트를 확인해 줘"),
        TaskRunReason.FAILED, NoticeBody.sentence("실행 중에 문제가 생겼어요", "실행 중에 문제가 생겼어"),
        TaskRunReason.INTERRUPTED, NoticeBody.sentence("서버가 다시 시작돼 실행이 끊겼어요", "서버가 다시 시작돼 실행이 끊겼어"));

    private final NotificationService notifications;
    private final ConversationPublicIdLookup conversations;
    private final ProactiveQuietHours quietHours;
    private final EvaluationNoticeClock evaluationClock;


    /**
     * 그 발화의 지금 상태에 맞는 알림을 만든다. 알릴 것이 없으면 아무것도 하지 않는다.
     *
     * @param task 그 발화의 작업
     * @param run 상태를 막 바꾼 발화
     */
    public void announce(Task task, TaskRun run) {
        announce(task, run, 0);
    }


    void announce(Task task, TaskRun run, long shellCalls) {
        if (task.kind() != TaskKind.TURN) {
            return;
        }
        NotifyPolicy policy = task.notifyPolicy();
        if (shellCalls > 0 && needsShellNotice(run, policy)) {
            notifications.notifyAt(
                task.ownerUserId(),
                NotificationKind.SHELL_USED,
                shellLine(shellCalls),
                NoticeBody.sentence("예약 작업이 실행 공간에서 명령을 실행했어요. 눌러서 실행 기록을 볼 수 있어요",
                    "예약 작업이 실행 공간에서 명령을 실행했어. 눌러서 실행 기록을 볼 수 있어"),
                NotificationTarget.execution(run.executionId()),
                // 평가 시나리오가 이 작업에 시각을 넣었으면 보낼 시각에만 그 시각을 쓴다(scenario-checks 설계 DECISION9)
                quietHours.unattendedNoticeAt(evaluationClock.noticeNow(task.id()).orElse(run.finishedAt())));
            return;
        }
        if (policy == NotifyPolicy.NEVER) {
            return;
        }
        switch (run.status()) {
            case SUCCEEDED -> {
                // 「보고할 것 없음」 으로 끝낸 발화는 알림 설정과 관계없이 알리지 않는다.
                if (policy == NotifyPolicy.ALWAYS && run.reason() != TaskRunReason.NOTHING_TO_REPORT) {
                    notifications.notify(
                        task.ownerUserId(),
                        NotificationKind.TASK_SUCCEEDED,
                        "「" + task.title() + "」 실행을 마쳤어요",
                        shellCalls > 0 ? shellBody(shellCalls) : NoticeBody.empty(),
                        resultTarget(task, run, shellCalls));
                }
            }
            case FAILED -> {
                NoticeBody line = REASON_LINES.get(run.reason());
                if (line != null) {
                    NoticeBody shell = shellBody(shellCalls);
                    notifications.notify(
                        task.ownerUserId(),
                        NotificationKind.TASK_FAILED,
                        "「" + task.title() + "」 실행이 실패했어요",
                        shellCalls > 0 ? NoticeBody.sentence(line.polite() + "\n" + shell.polite(), line.casual() + "\n" + shell.casual()) : line,
                        resultTarget(task, run, shellCalls));
                }
            }
            case SKIPPED -> {
                NoticeBody line = REASON_LINES.get(run.reason());
                if (line != null) {
                    notifications.notify(
                        task.ownerUserId(),
                        NotificationKind.TASK_SKIPPED,
                        "「" + task.title() + "」 실행을 건너뛰었어요",
                        line,
                        taskTarget(task));
                }
            }
            default -> {
                // 기다리는 줄, 도는 줄, 사용자가 중지한 줄은 알리지 않는다.
            }
        }
    }


    /** 결과 답이나 기존 실패 알림에 셸 사용을 표시할 곳이 없으면 셸 알림을 따로 남긴다. */
    private static boolean needsShellNotice(TaskRun run, NotifyPolicy policy) {
        return switch (run.status()) {
            case SUCCEEDED -> run.reason() == TaskRunReason.NOTHING_TO_REPORT;
            case CANCELLED -> true;
            case FAILED -> policy == NotifyPolicy.NEVER || !REASON_LINES.containsKey(run.reason());
            default -> false;
        };
    }


    /** 셸을 쓴 횟수를 알리는 문장이다. 존댓말 글은 제목에도 쓴다. */
    private static NoticeBody shellBody(long shellCalls) {
        return NoticeBody.sentence(shellLine(shellCalls), "셸 명령 " + shellCalls + "개를 실행했어");
    }


    /** 셸 사용 알림의 제목 줄이다. 평가 시나리오도 이 줄로 알림의 셸 호출 수를 대조한다. */
    public static String shellLine(long shellCalls) {
        return "셸 명령 " + shellCalls + "개를 실행했어요";
    }


    private NotificationTarget resultTarget(Task task, TaskRun run, long shellCalls) {
        return shellCalls > 0 ? NotificationTarget.execution(run.executionId()) : conversationOrTask(task, run);
    }


    /** 그 발화의 대화가 있으면 그 대화, 없으면 그 작업이다. */
    private NotificationTarget conversationOrTask(Task task, TaskRun run) {
        if (run.conversationId() == null) {
            return taskTarget(task);
        }
        UUID publicId = conversations.publicIdsOf(List.of(run.conversationId())).get(run.conversationId());
        return publicId == null
            ? taskTarget(task)
            : new NotificationTarget(NotificationTargetType.CONVERSATION, publicId);
    }


    private static NotificationTarget taskTarget(Task task) {
        return new NotificationTarget(NotificationTargetType.TASK, task.publicId());
    }
}
