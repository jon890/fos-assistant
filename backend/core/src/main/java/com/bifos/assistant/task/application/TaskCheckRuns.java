package com.bifos.assistant.task.application;

import com.bifos.assistant.chat.conversation.domain.RoomResult;
import com.bifos.assistant.chat.nextturn.application.RoomNotices;
import com.bifos.assistant.proactive.check.application.CheckResultMessages;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.proactive.check.watch.application.WatchResults;
import com.bifos.assistant.proactive.check.application.dto.WatchContext;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.WatchResult;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckSkippedReason;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.task.application.dto.LastSeen;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 살펴보기로 확인하는 발화(매일 깨우기, 조건 지켜보기)를 끝난 살펴보기 줄에 맞춰 닫고, 지켜보기의 지난 결과를 읽는다
 * (docs/features/proactive/condition-watch/design.md 의 「확인 실행」, 「알리기」, 「사이트가 막을 때」).
 *
 * <p>모든 메서드가 부르는 쪽의 트랜잭션 안에서 돈다. 잠그는 순서는 {@code task_run}, {@code app_user}, {@code task} 다. 알림의 외래 키가 사용자 줄을 잠그므로 고치기와 다시
 * 켜기({@link TaskService})처럼 작업 줄보다 사용자 줄을 먼저 잠근다. 결과 메시지는 다른 트랜잭션에서 쓰므로 사용자 줄을 잠그기 전에 쓴다. 잠근 뒤에 쓰면, 대화 줄을 쥔 채 사용자 줄을 기다리는
 * turn 과 서로 기다린다. 지난 결과는 작업 줄에 복사하지 않고 그 회차의 살펴보기
 * 줄에서 읽는다.
 */
@Component
@RequiredArgsConstructor
public class TaskCheckRuns {

    /** 돌아서 끝난 상태다. 건너뛴 회차와 아직 도는 회차는 사이트가 막았는지 볼 때 세지 않는다. */
    private static final Set<TaskRunStatus> RAN = Set.of(TaskRunStatus.SUCCEEDED, TaskRunStatus.FAILED, TaskRunStatus.CANCELLED);

    private final TaskRunRepository runs;
    private final TaskRepository tasks;
    private final ProactiveCheckRepository checks;
    private final WatchResults results;
    private final CheckResultMessages identities;
    private final RoomNotices rooms;
    private final TaskNotices notices;
    private final AppUserRepository users;
    private final PlatformTransactionManager transactionManager;


    /**
     * 끝난 살펴보기의 결과로 발화를 닫는다.
     *
     * @param run 잠그고 다시 읽은 {@code RUNNING} 발화
     * @return 닫았으면 참. 살펴보기가 없거나 아직 돌면 거짓이다
     */
    boolean close(TaskRun run, Instant now) {
        ProactiveCheck check = run.proactiveCheckId() == null ? null : checks.findById(run.proactiveCheckId()).orElse(null);
        if (check == null || check.status() == CheckStatus.RUNNING) {
            return false;
        }
        WatchResult result = check.trigger() == CheckTrigger.WATCH && check.status() == CheckStatus.SUCCEEDED
            && check.outcome() != CheckOutcome.INVALID_RESULT ? results.resultOf(check).orElse(null) : null;
        boolean written = result != null && (result.halted() || result.news()) && write(run, check, result);
        users.findByIdForUpdate(run.ownerUserId());
        Task task = tasks.findByIdForUpdate(run.taskId()).orElseThrow();
        if (task.kind() == TaskKind.WATCH) {
            closeWatch(task, run, check, result, written, now);
            return true;
        }
        if (check.skippedReason() != null) {
            run.skip(reasonOf(check.skippedReason()), now);
        } else if (check.status() == CheckStatus.SUCCEEDED) {
            run.succeed(check.rootExecutionId(), now);
        } else {
            run.fail(TaskRunReason.FAILED, now);
        }
        notices.announce(task, run);
        return true;
    }


    private static TaskRunReason reasonOf(CheckSkippedReason skipped) {
        return switch (skipped) {
            case NOTICE_LIMIT -> TaskRunReason.NOTICE_LIMIT;
            case SHARED_QUOTA_EXHAUSTED -> TaskRunReason.SHARED_QUOTA_EXHAUSTED;
            case NO_CHANGE, UNREAD_REPORT, QUIET_HOURS -> TaskRunReason.UNREAD_REPORT;
        };
    }


    /** 새 소식이면 알리고, 사이트가 막았으면 같은 트랜잭션에서 작업을 멈춘다. 그사이 사용자가 멈추거나 지웠으면 결과만 남기고 알리지 않는다. */
    private void closeWatch(Task task, TaskRun run, ProactiveCheck check, WatchResult result, boolean written, Instant now) {
        if (result == null) {
            run.fail(TaskRunReason.FAILED, check.rootExecutionId(), now);
            notices.announce(task, run);
        } else if (result.halted()) {
            run.fail(TaskRunReason.SITE_BLOCKED, check.rootExecutionId(), now);
            if (task.pause()) {
                notices.watchHalted(task, run, written);
            }
        } else if (result.news() && task.state() == TaskState.ACTIVE) {
            run.succeed(check.rootExecutionId(), now);
            notices.watchNews(task, run, result.notice(), written);
        } else {
            run.succeedQuietly(check.rootExecutionId(), now);
        }
    }


    /**
     * 기본 대화에 결과 메시지를 남긴다. 켜진 작업만 남긴다. 새 트랜잭션에서 쓰고, 실패하면 거짓이다. 닫기가 되돌아가 다시 돌면 앞에서 쓴 메시지를 그대로 쓴다.
     *
     * <p>작업도 새 트랜잭션에서 읽는다. 닫기의 트랜잭션에서 먼저 읽으면 잠근 뒤에도 잠그기 전의 상태를 본다.
     */
    private boolean write(TaskRun run, ProactiveCheck check, WatchResult result) {
        TransactionTemplate fresh = new TransactionTemplate(transactionManager);
        fresh.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        Task task = fresh.execute(status -> tasks.findById(run.taskId()).orElseThrow());
        if (task.state() != TaskState.ACTIVE) {
            return false;
        }
        RoomResult.Source web = result.source() == null ? null : new RoomResult.Source("WEB", null, null);
        RoomResult.Link link = result.source() == null ? null : new RoomResult.Link("ORIGINAL", result.source(), null);
        List<RoomResult.Line> lines = new ArrayList<>();
        lines.add(line("WATCH_TITLE", "「" + task.title() + "」 " + (result.halted() ? "지켜보기를 멈췄어요" : "소식이 있어요"), null, null));
        lines.add(line("WATCH_NOTICE", result.halted() ? "사이트가 접근을 막았어요: " + result.halt() : result.notice(), null, null));
        lines.add(line("WATCH_STATE", result.state(), web, link));
        return rooms.watchResult(task.ownerUserId(), new RoomResult(RoomResult.VERSION, RoomResult.WATCH, identities.agentOf(check.agentId()), lines,
            check.rootExecutionId(), null, new RoomResult.Watch(task.publicId(), check.finishedAt(), result.halted())));
    }


    private static RoomResult.Line line(String type, String text, RoomResult.Source source, RoomResult.Link link) {
        return new RoomResult.Line(type, text, source, link);
    }


    /** 지켜보기 한 번의 입력 재료다. 실패한 회차는 건너뛰고 끝까지 본 회차의 상태를 준다. 사용자가 다시 켠 작업에는 그 뒤에 막힌 일만 준다. */
    WatchContext context(Long ownerUserId, Long taskId) {
        Task task = tasks.findById(taskId).orElseThrow();
        WatchContext.Past last = runs
            .findFirstByTaskIdAndStatusAndProactiveCheckIdIsNotNullOrderByScheduledForDescIdDesc(taskId, TaskRunStatus.SUCCEEDED)
            .map(run -> past(run, false)).orElse(null);
        WatchContext.Past notified = runs
            .findFirstByTaskIdAndStatusAndReasonIsNullAndProactiveCheckIdIsNotNullOrderByScheduledForDescIdDesc(taskId, TaskRunStatus.SUCCEEDED)
            .map(run -> past(run, true)).orElse(null);
        List<WatchContext.Blocked> blocked = tasks
            .findByOwnerUserIdAndKindAndStateNotOrderByIdDesc(ownerUserId, TaskKind.WATCH, TaskState.ARCHIVED).stream()
            .filter(other -> !other.id().equals(taskId) && blockedRun(other)
                .filter(run -> task.resumedAt() == null || run.finishedAt().isAfter(task.resumedAt())).isPresent())
            .map(other -> new WatchContext.Blocked(other.title(), lastSeen(other).map(LastSeen::state).orElse(null)))
            .toList();
        return new WatchContext(task.title(), task.instruction(), last, notified, blocked);
    }


    private WatchContext.Past past(TaskRun run, boolean notice) {
        ProactiveCheck check = checks.findById(run.proactiveCheckId()).orElseThrow();
        String text = results.resultOf(check).map(result -> notice ? result.notice() : result.state()).orElse(null);
        return new WatchContext.Past(check.finishedAt(), text);
    }


    /**
     * 사이트가 막아 멈춘 채인 지켜보기인가. 돌아 본 마지막 회차로 정한다. 멈춘 뒤 건너뛴 회차는 보지 않는다. 사용자가 다시 켠 뒤 확인 없이 직접 멈췄으면 막힌 일이 아니다.
     */
    boolean blocked(Task task) {
        return blockedRun(task).isPresent();
    }


    private Optional<TaskRun> blockedRun(Task task) {
        return task.kind() != TaskKind.WATCH || task.state() != TaskState.PAUSED ? Optional.empty()
            : runs.findFirstByTaskIdAndStatusInOrderByScheduledForDescIdDesc(task.id(), RAN).filter(run -> blockedBy(task, run));
    }


    private static boolean blockedBy(Task task, TaskRun run) {
        return task.state() == TaskState.PAUSED && run.reason() == TaskRunReason.SITE_BLOCKED
            && (task.resumedAt() == null || run.finishedAt().isAfter(task.resumedAt()));
    }


    /** 마지막으로 돌아 본 회차다. 아직 확인하지 않았으면 비어 있다. */
    Optional<LastSeen> lastSeen(Task task) {
        return runs.findFirstByTaskIdAndStatusInOrderByScheduledForDescIdDesc(task.id(), RAN)
            .map(run -> new LastSeen(run.finishedAt(), Optional.ofNullable(run.proactiveCheckId()).flatMap(checks::findById).flatMap(results::resultOf)
                .map(result -> result.halted() ? result.halt() : result.state()).orElse(null),
                blockedBy(task, run)));
    }
}
