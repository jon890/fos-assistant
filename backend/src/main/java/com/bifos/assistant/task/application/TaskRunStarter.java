package com.bifos.assistant.task.application;

import com.bifos.assistant.task.config.TaskProperties;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.dto.ChatTurn;
import com.bifos.assistant.chat.turn.application.dto.DelegatedSkillCommand;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.orchestration.application.SkillDelegations;
import com.bifos.assistant.orchestration.application.dto.SkillDelegationRun;
import com.bifos.assistant.proactive.check.application.ProactiveCheckService;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.infra.TaskRepository;
import com.bifos.assistant.task.infra.TaskRunRepository;
import com.bifos.assistant.user.application.port.SignInRevocation;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@code QUEUED} 발화를 작업 주인의 대화 turn 으로 연다(ADR-076).
 *
 * <p>규칙은 {@code docs/features/schedule.md} 의 「시작」 이 갖는다. 상태 판정과 건너뛰기와 대화 준비는 줄을 잠그고 다시 읽는 짧은
 * 트랜잭션이다. turn 은 그 밖에서 가상 스레드로 돌고, 위임 결과를 전하는 자동 turn 과 같은 모양이다
 * ({@code DelegationWakeService}). 예약 turn 을 위한 판정이나 허락을 따로 두지 않는다. 쓰기 도구는 사람이 보낸 turn 과 같은
 * 승인 경로를 탄다.
 *
 * <p>잠금은 {@link TurnCancellation} 의 메모리 맵처럼 서버 하나를 전제로 한다. DB 줄은 {@code task_run} 다음 {@code task} 순서로 잠근다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TaskRunStarter {

    /** 답 전체가 이 표시면 그 발화는 알릴 것 없이 끝난다. 앞뒤 공백만 무시하고 대소문자는 가린다. */
    static final String NOTHING_TO_REPORT = "[SILENT]";

    private final TaskRunRepository runs;
    private final TaskRepository tasks;
    private final AppUserRepository users;
    private final SignInRevocation revocation;
    private final AgentService agents;
    private final ConversationRepository conversations;
    private final ChatService chat;
    private final SkillDelegations skillDelegations;
    private final TurnCancellation turns;
    private final ConversationEventHub hub;
    private final TaskNotices notices;
    private final ProactiveScheduleService schedules;
    private final ProactiveCheckService proactiveChecks;
    private final ProactiveCheckRepository checks;
    private final BriefingTargets briefings;
    private final TaskProperties properties;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final BackgroundTasks backgroundTasks;


    /**
     * {@code QUEUED} 줄을 예정 시각 순으로 열어 본다. 한 줄의 실패는 그 줄에서 멈추고 다음 줄로 간다.
     *
     * @return turn 을 연 줄 수
     */
    public int startQueued(Instant now) {
        recoverChecks(now);
        List<TaskRun> queued = runs.findByStatusOrderByScheduledForAscIdAsc(TaskRunStatus.QUEUED);
        int started = 0;
        for (TaskRun run : queued) {
            try {
                if (start(run.id(), now)) {
                    started++;
                }
            } catch (RuntimeException ex) {
                log.warn("예약 작업의 발화를 열지 못했다 taskRunId={}", run.id(), ex);
            }
        }
        return started;
    }


    /**
     * 줄 하나를 판정하고, 열 수 있으면 잠금을 얻어 {@code RUNNING} 으로 바꾸고 turn 을 띄운다.
     *
     * @return turn 을 띄웠으면 true
     */
    private boolean start(Long runId, Instant now) {
        Prepared prepared = transactions.execute(status -> prepare(runId, now));
        if (prepared == null) {
            return false;
        }
        if (prepared.kind() == TaskKind.CHECK) {
            return startCheck(runId, prepared, now);
        }
        if (prepared.kind() == TaskKind.BRIEFING) {
            return briefings.start(prepared.owner(),
                (checkId, conversationId) -> Boolean.TRUE.equals(
                    transactions.execute(status -> markCheckRunning(runId, checkId, conversationId, now))),
                reason -> skipCheck(runId, reason, now));
        }
        TurnHandle handle;
        try {
            // 「/에이전트 · 스킬」 은 맡긴 실행 줄이 사용자 한도를 세므로 대화 잠금만 잡는다.
            handle = DelegatedSkillCommand.parse(prepared.instruction()).isPresent()
                ? turns.openLockOnly(prepared.owner().id(), prepared.conversationId())
                : turns.open(prepared.owner().id(), prepared.conversationId());
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.CONVERSATION_BUSY || ex.code() == ErrorCode.USER_BUSY) {
                // QUEUED 로 두고 다음 tick 에 다시 본다. 만든 대화는 줄에 남아 다시 쓴다.
                return false;
            }
            throw ex;
        }
        boolean marked;
        try {
            marked = Boolean.TRUE.equals(transactions.execute(status -> markRunning(runId, now)));
        } catch (RuntimeException ex) {
            log.warn("예약 작업의 발화를 도는 중으로 적지 못했다 taskRunId={}", runId, ex);
            marked = false;
        }
        if (!marked) {
            turns.close(handle);
            return false;
        }
        try {
            backgroundTasks.start("task-run-" + runId, () -> runTurn(runId, prepared, handle));
        } catch (RuntimeException | Error ex) {
            log.warn("예약 작업의 turn 스레드를 띄우지 못했다 taskRunId={}", runId, ex);
            finishSafely(runId, null, null, false, true);
            turns.close(handle);
            return false;
        }
        return true;
    }


    /**
     * 줄을 잠그고 다시 읽어 「시작」 표를 차례로 본다. 열 수 없으면 건너뛰고 알린다. 열 수 있으면 대화를 준비해 줄에 적는다.
     *
     * @return 열 준비가 됐으면 그 값, 아니면 null
     */
    private Prepared prepare(Long runId, Instant now) {
        TaskRun run = runs.findByIdForUpdate(runId).orElse(null);
        if (run == null || run.status() != TaskRunStatus.QUEUED) {
            return null;
        }
        Task task = tasks.findById(run.taskId()).orElseThrow();
        if (task.state() != TaskState.ACTIVE) {
            skip(task, run, TaskRunReason.PAUSED, now);
            return null;
        }
        Optional<AppUser> found = users.findById(task.ownerUserId());
        if (found.isEmpty() || revocation.revoked(found.get().email())) {
            skip(task, run, TaskRunReason.OWNER_REVOKED, now);
            return null;
        }
        AppUser user = found.get();
        CurrentUser owner = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        // 아침 브리핑은 발화 때 기본 비서를 다시 찾는다(BriefingTargets).
        if (task.kind() != TaskKind.BRIEFING && !agentUsable(owner, task)) {
            skip(task, run, TaskRunReason.AGENT_UNAVAILABLE, now);
            return null;
        }
        if (!now.isBefore(run.createdAt().plus(properties.startTimeout()))) {
            skip(task, run, TaskRunReason.BUSY, now);
            return null;
        }
        if (task.kind() == TaskKind.BRIEFING) {
            return new Prepared(owner, null, task.kind(), null, task.title(), null);
        }
        String agentCode = agents.findById(task.agentId()).orElseThrow().code();
        Long conversationId = task.kind() == TaskKind.CHECK ? null : conversationFor(task, run, now);
        return new Prepared(owner, agentCode, task.kind(), conversationId, task.title(), task.instruction());
    }


    /** 주인이 그 작업의 에이전트로 대화를 시작할 수 있는가. 지웠거나 껐으면 false 다. */
    private boolean agentUsable(CurrentUser owner, Task task) {
        Optional<Agent> agent = agents.findById(task.agentId());
        if (agent.isEmpty() || agent.get().isDeleted()) {
            return false;
        }
        try {
            agents.requireStartable(owner, agent.get().code());
        } catch (ApiException ex) {
            return false;
        }
        return true;
    }


    /** 깨우기 작업은 점검 대화에서 {@code SCHEDULED} 살펴보기를 열고, 일반 예약 대화는 열지 않는다. */
    private boolean startCheck(Long runId, Prepared prepared, Instant now) {
        try {
            if (!schedules.schedulingAvailable(prepared.owner(), prepared.agentCode())) {
                skipCheck(runId, TaskRunReason.AGENT_UNAVAILABLE, now);
                return false;
            }
            proactiveChecks.startScheduled(prepared.owner(), prepared.agentCode(), check -> {
                Boolean marked = transactions.execute(
                    status -> markCheckRunning(runId, check.id(), check.conversationId(), now));
                if (!Boolean.TRUE.equals(marked)) {
                    throw new IllegalStateException("scheduled proactive check could not link its task run");
                }
            });
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.USER_BUSY || ex.code() == ErrorCode.CONVERSATION_BUSY) {
                return false;
            }
            skipCheck(runId, TaskRunReason.AGENT_UNAVAILABLE, now);
            return false;
        }
        return true;
    }


    /** 끝난 살펴보기의 루트 실행과 결과를 {@code task_run} 에 회복한다. 재기동 뒤에도 다음 tick 이 다시 맞춘다. */
    private void recoverChecks(Instant now) {
        for (TaskRun run : runs.findByStatusAndProactiveCheckIdIsNotNull(TaskRunStatus.RUNNING)) {
            try {
                transactions.executeWithoutResult(status -> recoverCheck(run.id(), now));
            } catch (RuntimeException ex) {
                log.warn("매일 깨우기 결과를 회복하지 못했다 taskRunId={}", run.id(), ex);
            }
        }
    }


    private void recoverCheck(Long runId, Instant now) {
        TaskRun run = runs.findByIdForUpdate(runId).orElse(null);
        if (run == null || run.status() != TaskRunStatus.RUNNING || run.proactiveCheckId() == null) {
            return;
        }
        var check = checks.findById(run.proactiveCheckId()).orElse(null);
        if (check == null || check.status() == CheckStatus.RUNNING) {
            return;
        }
        if (check.skippedReason() != null) {
            run.skip(TaskRunReason.UNREAD_REPORT, now);
        } else if (check.status() == CheckStatus.SUCCEEDED) {
            run.succeed(check.rootExecutionId(), now);
        } else {
            run.fail(TaskRunReason.FAILED, now);
        }
        notices.announce(tasks.findById(run.taskId()).orElseThrow(), run);
    }


    private void skipCheck(Long runId, TaskRunReason reason, Instant now) {
        transactions.executeWithoutResult(status -> {
            TaskRun run = runs.findByIdForUpdate(runId).orElse(null);
            if (run == null || run.status() != TaskRunStatus.QUEUED) {
                return;
            }
            Task task = tasks.findById(run.taskId()).orElseThrow();
            skip(task, run, reason, now);
        });
    }


    private boolean markCheckRunning(Long runId, Long checkId, Long conversationId, Instant now) {
        TaskRun run = runs.findByIdForUpdate(runId).orElse(null);
        if (run == null || run.status() != TaskRunStatus.QUEUED) {
            return false;
        }
        Task task = tasks.findByIdForUpdate(run.taskId()).orElseThrow();
        if (task.state() != TaskState.ACTIVE) {
            skip(task, run, TaskRunReason.PAUSED, now);
            return false;
        }
        run.useProactiveCheck(checkId);
        run.useConversation(conversationId);
        run.start(now);
        return true;
    }


    /**
     * 이 줄이 결과를 남길 대화를 정하고 줄에 적는다.
     *
     * <p>줄이 이미 대화를 가졌고 그 대화가 지워지지 않았고 에이전트가 같으면 그것을 다시 쓴다. 앞 tick 에서 잠금을 얻지 못한 줄이다.
     * 기다리는 동안 대화를 지우거나 에이전트를 바꿨으면 다시 정한다. 버린 {@code NEW_PER_RUN} 대화는 메시지가 없으면 지운다.
     * {@code SINGLE} 은 작업의 대화가 지워지지 않았고 에이전트가 같으면 그것을, 아니면 새로 만들어 작업에도 적는다.
     * 대화의 에이전트는 바뀌지 않기 때문이다.
     */
    private Long conversationFor(Task task, TaskRun run, Instant now) {
        if (run.conversationId() != null
            && conversations
                .findByIdAndUserIdAndDeletedAtIsNull(run.conversationId(), task.ownerUserId())
                .filter(conversation -> conversation.agentId().equals(task.agentId()))
                .isPresent()) {
            return withTaskTier(task, run.conversationId());
        }
        if (run.conversationId() != null && task.conversationMode() == ConversationMode.NEW_PER_RUN) {
            chat.discardEmptyTaskConversation(run.conversationId());
        }
        Long conversationId;
        if (task.conversationMode() == ConversationMode.SINGLE) {
            conversationId = reusableConversation(task).orElseGet(() -> {
                Long created = chat.startForTask(task.ownerUserId(), task.agentId(), task.title(), task.id())
                    .id();
                // 잠그지 않고 읽은 task 를 고치면 그 줄 전체를 읽은 때의 값으로 덮는다. 대화 칸만 적는다.
                tasks.useConversation(task.id(), created, now.truncatedTo(ChronoUnit.MICROS));
                return created;
            });
        } else {
            conversationId = chat.startForTask(task.ownerUserId(), task.agentId(), task.title(), task.id())
                .id();
        }
        run.useConversation(conversationId);
        return withTaskTier(task, conversationId);
    }


    /**
     * 작업이 단계를 골랐으면 그 대화가 그 단계를 고르게 한다. 비었으면 대화의 선택을 건드리지 않는다.
     *
     * <p>단계가 빈 작업은 {@code SINGLE} 대화에서 사용자가 고른 모델을 지우지 않는다. 대화 엔티티를 읽어 고치지 않고 조건부
     * update 질의로 그 칸만 적는다. 엔티티를 고치면 commit 때 다른 트랜잭션이 쓴 칸까지 읽은 때의 값으로 되돌린다.
     *
     * <p>영속성 컨텍스트의 대화 엔티티는 옛 선택을 그대로 들고 있다. 이 호출 뒤 같은 트랜잭션에서 그 엔티티를 고치지 않는다.
     */
    private Long withTaskTier(Task task, Long conversationId) {
        if (task.modelTier() != null) {
            chat.chooseTierForTask(conversationId, task.modelTier());
        }
        return conversationId;
    }


    private Optional<Long> reusableConversation(Task task) {
        if (task.conversationId() == null) {
            return Optional.empty();
        }
        return conversations
            .findByIdAndUserIdAndDeletedAtIsNull(task.conversationId(), task.ownerUserId())
            .filter(conversation -> conversation.agentId().equals(task.agentId()))
            .map(Conversation::id);
    }


    /** 줄과 작업을 차례로 잠그고 다시 읽는다. 아직 {@code QUEUED} 이고 작업이 {@code ACTIVE} 일 때만 {@code RUNNING} 으로 바꾼다. */
    private boolean markRunning(Long runId, Instant now) {
        TaskRun run = runs.findByIdForUpdate(runId).orElse(null);
        if (run == null || run.status() != TaskRunStatus.QUEUED) {
            return false;
        }
        Task task = tasks.findByIdForUpdate(run.taskId()).orElseThrow();
        if (task.state() != TaskState.ACTIVE) {
            skip(task, run, TaskRunReason.PAUSED, now);
            return false;
        }
        run.start(now);
        return true;
    }


    /** turn 을 돌리고 결과를 적은 뒤 잠금을 푼다. 결과를 잠금을 풀기 전에 적는다. */
    private void runTurn(Long runId, Prepared prepared, TurnHandle handle) {
        Long conversationId = prepared.conversationId();
        try {
            if (DelegatedSkillCommand.parse(prepared.instruction()).isPresent()) {
                // 「/에이전트 이름 · 스킬」 은 대화 turn 없이 그 에이전트에게 맡긴다. 결과는 turn 잠금이 풀린 뒤 깨우기가 전한다(스펙 DECISION27).
                SkillDelegationRun delegated = skillDelegations.runScheduled(
                    prepared.owner(), conversationId, "예약 작업 「" + prepared.title() + "」 을 시작했어요", prepared.instruction());
                finishSafely(runId, delegated.executionId(), delegated.output(), delegated.status() == ExecutionStatus.CANCELLED,
                    delegated.status() == ExecutionStatus.FAILED);
                return;
            }
            ChatTurn turn = chat.runScheduledTurn(
                prepared.owner(),
                conversationId,
                handle,
                "예약 작업 「" + prepared.title() + "」 을 시작했어요",
                prepared.instruction(),
                event -> hub.publish(conversationId, event));
            finishSafely(runId, turn.executionId(), turn.assistantText(), turn.cancelled(), false);
        } catch (ApiException ex) {
            log.warn("예약 작업의 turn 이 실패했다 taskRunId={} code={}", runId, ex.code(), ex);
            hub.publish(conversationId, ChatEvent.error(ex.code().name(), ex.getMessage()));
            finishSafely(runId, null, null, false, true);
        } catch (RuntimeException ex) {
            log.error("예약 작업의 turn 이 예외로 끝났다 taskRunId={}", runId, ex);
            hub.publish(conversationId, ChatEvent.error("INTERNAL_ERROR", "internal error"));
            finishSafely(runId, null, null, false, true);
        } finally {
            turns.close(handle);
        }
    }


    /**
     * 도는 줄의 결과를 적고 알린다. 적지 못해도 예외를 올리지 않는다. 그 줄은 {@code RUNNING} 으로 남아 다음 기동의 정리가
     * 닫는다.
     *
     * <p>답 전체가 {@link #NOTHING_TO_REPORT} 면 「보고할 것 없음」 으로 닫고, {@code NEW_PER_RUN} 대화는 같은 트랜잭션에서
     * 목록에서만 뺀다. 대화를 지우지 않으므로 실행 기록에서 그 대화를 열 수 있다.
     *
     * @param answer turn 의 마지막 답 글. 실패했거나 답이 없으면 null
     */
    private void finishSafely(Long runId, Long executionId, String answer, boolean cancelled, boolean failed) {
        try {
            transactions.executeWithoutResult(status -> {
                TaskRun run = runs.findByIdForUpdate(runId).orElse(null);
                if (run == null || run.status() != TaskRunStatus.RUNNING) {
                    return;
                }
                Instant now = clock.instant();
                Task task = tasks.findById(run.taskId()).orElseThrow();
                if (failed) {
                    run.fail(TaskRunReason.FAILED, now);
                } else if (cancelled) {
                    run.cancel(executionId, now);
                } else if (answer != null && NOTHING_TO_REPORT.equals(answer.strip())) {
                    run.succeedQuietly(executionId, now);
                    // 발화 중에 SINGLE 을 NEW_PER_RUN 으로 바꿔도 작업에 남은 SINGLE 대화는 숨기지 않는다.
                    if (task.conversationMode() == ConversationMode.NEW_PER_RUN
                        && run.conversationId() != null
                        && !run.conversationId().equals(task.conversationId())) {
                        chat.hideTaskConversation(run.conversationId(), now);
                    }
                } else {
                    run.succeed(executionId, now);
                }
                notices.announce(task, run);
            });
        } catch (RuntimeException ex) {
            log.warn("예약 작업의 발화 결과를 적지 못했다 taskRunId={}", runId, ex);
        }
    }


    /** 쓰지 않은 빈 {@code NEW_PER_RUN} 대화를 정리하고 발화를 건너뛰어 알린다. */
    private void skip(Task task, TaskRun run, TaskRunReason reason, Instant now) {
        if (task.conversationMode() == ConversationMode.NEW_PER_RUN && run.conversationId() != null) {
            if (chat.discardEmptyTaskConversation(run.conversationId())) {
                run.forgetConversation();
            }
        }
        run.skip(reason, now);
        notices.announce(task, run);
    }


    /** 열 준비가 끝난 줄이다. turn 스레드가 받는다. */
    private record Prepared(
        CurrentUser owner,
        String agentCode,
        TaskKind kind,
        Long conversationId,
        String title,
        String instruction) {
    }
}
