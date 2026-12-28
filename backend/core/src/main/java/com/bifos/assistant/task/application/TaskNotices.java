package com.bifos.assistant.task.application;

import com.bifos.assistant.chat.conversation.application.ConversationPublicIdLookup;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

/**
 * 끝난 발화를 작업 주인에게 알린다.
 *
 * <p>무엇을 언제 알리는지는 {@code docs/features/proactive/schedule/flow.md} 의 「알림(예약 작업)」 이, 제목과 까닭 한 줄과 누르면 가는 곳은 이 클래스가 갖는다.
 * 알림은 작업의 알림 설정을 따르고 발화의 상태를 바꾸는 트랜잭션 안에서 만든다. 셸 사용은 알리지 않고 실행 기록에만 남는다(알림 스펙 DECISION25).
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
        TaskRunReason.BLOCKED,
        NoticeBody.sentence("비서의 안전 장치를 확인하지 못해 보지 않았어요. 다음 시각에 다시 확인해요", "비서의 안전 장치를 확인하지 못해 보지 않았어. 다음 시각에 다시 확인할게"),
        TaskRunReason.FAILED, NoticeBody.sentence("실행 중에 문제가 생겼어요", "실행 중에 문제가 생겼어"),
        TaskRunReason.INTERRUPTED, NoticeBody.sentence("서버가 다시 시작돼 실행이 끊겼어요", "서버가 다시 시작돼 실행이 끊겼어"));

    /** 하루 한도로 건너뛴 발화의 까닭과 다시 되는 때다. 하루에 하나만 알리므로 다른 작업도 쉴 수 있다고 함께 적는다. */
    private static final NoticeBody QUOTA_LINE = NoticeBody.sentence(
        "오늘 공용 사용량을 다 썼어요. 한국 시간 0시부터 다시 할 수 있어요. 그때까지 다른 예약 작업도 쉴 수 있어요.",
        "오늘 공용 사용량을 다 썼어. 한국 시간 0시부터 다시 할 수 있어. 그때까지 다른 예약 작업도 쉴 수 있어.");

    /** 지켜보기에서 회차마다 알리지 않는 건너뜀이다. 하루 한도는 작업을 가리지 않고 하루에 하나만 따로 알린다. 다음 시각에 다시 보므로 이어진 실패를 셀 때도 없는 회차로 본다. */
    private static final Set<TaskRunReason> UNTOLD_SKIPS = Set.of(TaskRunReason.BUSY, TaskRunReason.MISSED, TaskRunReason.PAUSED,
        TaskRunReason.SHARED_QUOTA_EXHAUSTED);

    private final NotificationService notifications;
    private final ConversationPublicIdLookup conversations;
    private final TaskRunRepository runs;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;


    /**
     * 그 발화의 지금 상태에 맞는 알림을 만든다. 알릴 것이 없으면 아무것도 하지 않는다.
     *
     * @param task 그 발화의 작업
     * @param run 상태를 막 바꾼 발화
     */
    public void announce(Task task, TaskRun run) {
        announce(task, run, null);
    }


    /**
     * 그 발화의 지금 상태에 맞는 알림을 만든다. 완료 알림의 본문은 모델이 답 끝에 쓴 요약 한 줄이다.
     *
     * @param summary 답 끝에서 뗀 알림용 요약 한 줄. 없으면 null 이고 본문이 빈다
     */
    void announce(Task task, TaskRun run, String summary) {
        if (run.status() == TaskRunStatus.SKIPPED && run.reason() == TaskRunReason.SHARED_QUOTA_EXHAUSTED) {
            announceQuotaSkip(task);
            return;
        }
        if (task.kind() == TaskKind.WATCH) {
            announceWatchProblem(task, run);
            return;
        }
        if (task.kind() != TaskKind.TURN) {
            return;
        }
        NotifyPolicy policy = task.notifyPolicy();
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
                        summary == null ? NoticeBody.empty() : NoticeBody.model(summary),
                        conversationOrTask(task, run));
                }
            }
            case FAILED -> {
                NoticeBody line = REASON_LINES.get(run.reason());
                if (line != null) {
                    notifications.notify(
                        task.ownerUserId(),
                        NotificationKind.TASK_FAILED,
                        "「" + task.title() + "」 실행이 실패했어요",
                        line,
                        conversationOrTask(task, run));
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


    /**
     * 하루 한도로 건너뛴 예약 작업, 지켜보기, 아침 브리핑을 서비스 시간대의 하루에 하나만 알린다(usage-daily-quota 설계 "하루 한 번"). 알림을 끈 예약 작업은 그 하나로
     * 세지 않는다. 매일 깨우기는 사용자가 시킨 작업이 아니라 알리지 않는다. 함께 건너뛴 발화가 둘을 만들지 않게 부르는 쪽이 사용자 줄을 먼저 잠근다.
     */
    private void announceQuotaSkip(Task task) {
        if (task.kind() == TaskKind.CHECK || task.kind() == TaskKind.TURN && task.notifyPolicy() == NotifyPolicy.NEVER) {
            return;
        }
        LocalDate today = LocalDate.ofInstant(clock.instant(), serviceTime.zone());
        notifications.notifyOnce(
            task.ownerUserId(),
            NotificationKind.TASK_SKIPPED,
            "「" + task.title() + "」 실행을 건너뛰었어요",
            QUOTA_LINE,
            taskTarget(task),
            UUID.nameUUIDFromBytes(("shared-quota-skipped:" + today).getBytes(StandardCharsets.UTF_8)));
    }


    /**
     * 지켜보기의 새 소식이다. 누르면 결과 메시지로 가고, 그 메시지를 남기지 못했으면 작업 화면으로 간다(condition-watch 설계 「알리기」).
     *
     * @param notice 비서가 쓴 알림 한 줄
     * @param written 결과 메시지를 기본 대화에 남겼는가
     */
    void watchNews(Task task, TaskRun run, String notice, boolean written) {
        notifications.notify(task.ownerUserId(), NotificationKind.TASK_SUCCEEDED, "「" + task.title() + "」 소식이 있어요",
            NoticeBody.model(notice), watchTarget(task, run, written));
    }


    /** 사이트가 막아 지켜보기를 멈췄다. 멈춘 회차에 한 번만 부른다. */
    void watchHalted(Task task, TaskRun run, boolean written) {
        notifications.notify(task.ownerUserId(), NotificationKind.TASK_FAILED, "「" + task.title() + "」 지켜보기를 멈췄어요",
            NoticeBody.sentence("사이트가 접근을 막았어요", "사이트가 접근을 막았어"), watchTarget(task, run, written));
    }


    private static NotificationTarget watchTarget(Task task, TaskRun run, boolean written) {
        return written && run.executionId() != null ? NotificationTarget.resultMessage(run.executionId()) : taskTarget(task);
    }


    /** 지켜보기의 실패와 건너뜀은 같은 까닭이 이어지는 동안 처음만 알린다. 성공한 회차가 있거나 사용자가 다시 켜면 처음부터 다시 센다(condition-watch 설계 「알리기」). */
    private void announceWatchProblem(Task task, TaskRun run) {
        boolean failed = run.status() == TaskRunStatus.FAILED;
        if (!failed && run.status() != TaskRunStatus.SKIPPED) {
            // 막 만든 회차와 성공한 회차는 까닭이 비어 있어 아래 표에서 찾을 수 없다
            return;
        }
        NoticeBody line = UNTOLD_SKIPS.contains(run.reason()) ? null : REASON_LINES.get(run.reason());
        if (line == null) {
            return;
        }
        boolean repeated = runs.findBeforeExcept(task.id(), run.scheduledFor(), UNTOLD_SKIPS, PageRequest.of(0, 1)).stream()
            .filter(before -> task.resumedAt() == null || before.scheduledFor().isAfter(task.resumedAt()))
            .anyMatch(before -> before.status() == run.status() && before.reason() == run.reason());
        if (!repeated) {
            notifications.notify(task.ownerUserId(), failed ? NotificationKind.TASK_FAILED : NotificationKind.TASK_SKIPPED,
                "「" + task.title() + (failed ? "」 확인이 실패했어요" : "」 확인을 건너뛰었어요"), line, taskTarget(task));
        }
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
