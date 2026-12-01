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
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.model.domain.type.ModelTier;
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
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@code QUEUED} 발화를 작업 주인의 기본 대화 turn 으로 연다(ADR-076, ADR-20261130 / room-results).
 *
 * <p>규칙은 {@code docs/features/proactive/schedule/README.md} 의 「시작」 이 갖는다. 상태 판정과 건너뛰기와 대화 준비는 줄을 잠그고 다시 읽는 짧은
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
    private final RoomConversations rooms;
    private final ChatMessageRepository messages;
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
        // 깨우기 작업은 그 작업의 에이전트로, 예약 작업은 기본 대화의 에이전트(기본 비서)로 돈다. 전문 에이전트로 만든 작업도 같다.
        // 아침 브리핑은 발화 때 기본 비서를 다시 찾는다(BriefingTargets).
        boolean briefing = task.kind() == TaskKind.BRIEFING;
        Optional<Conversation> room = task.kind() == TaskKind.TURN ? roomOf(owner) : Optional.empty();
        Long agentId = task.kind() == TaskKind.CHECK ? task.agentId() : room.map(Conversation::agentId).orElse(null);
        Optional<Agent> agent = briefing ? Optional.empty() : usableAgent(owner, agentId);
        if (!briefing && agent.isEmpty()) {
            skip(task, run, TaskRunReason.AGENT_UNAVAILABLE, now);
            return null;
        }
        if (!now.isBefore(run.createdAt().plus(properties.startTimeout()))) {
            skip(task, run, TaskRunReason.BUSY, now);
            return null;
        }
        if (briefing) {
            return new Prepared(owner, null, task.kind(), null, task.title(), null, task.modelTier());
        }
        Long conversationId = room.map(conversation -> conversationFor(run, conversation)).orElse(null);
        return new Prepared(
            owner, agent.get().code(), task.kind(), conversationId, task.title(), task.instruction(), task.modelTier());
    }


    /** 주인의 기본 대화. 없으면 만든다. 기본 비서가 없어 만들 수 없으면 비어 있다. */
    private Optional<Conversation> roomOf(CurrentUser owner) {
        try {
            return Optional.of(rooms.findOrCreate(owner));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.AGENT_NOT_FOUND) {
                return Optional.empty();
            }
            throw ex;
        }
    }


    /** 주인이 그 에이전트로 대화를 시작할 수 있으면 그 에이전트. 없거나 지웠거나 껐으면 비어 있다. */
    private Optional<Agent> usableAgent(CurrentUser owner, Long agentId) {
        Optional<Agent> agent = agentId == null ? Optional.empty() : agents.findById(agentId);
        if (agent.isEmpty() || agent.get().isDeleted()) {
            return Optional.empty();
        }
        try {
            agents.requireStartable(owner, agent.get().code());
        } catch (ApiException ex) {
            return Optional.empty();
        }
        return agent;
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
     * 이 줄이 결과를 남길 대화로 기본 대화를 적는다. 작업의 대화 방식({@code NEW_PER_RUN}, {@code SINGLE})은 더 보지 않는다.
     *
     * <p>배포 전에 이 줄이 미리 만든 빈 작업 대화는 지운다. 메시지가 있으면 남는다. 작업의 모델 단계는 대화에 적지 않고 turn 에 넘긴다.
     */
    private Long conversationFor(TaskRun run, Conversation room) {
        if (run.conversationId() != null && !run.conversationId().equals(room.id())) {
            chat.discardEmptyTaskConversation(run.conversationId());
        }
        run.useConversation(room.id());
        return room.id();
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
        // 시작 알림 줄을 남겼는가. 남기기 전에 실패한 발화는 기본 대화에 남긴 것이 없어 실패 알림이 작업으로 데려간다.
        AtomicBoolean noticed = new AtomicBoolean();
        String notice = "예약 작업 「" + prepared.title() + "」 을 시작했어요";
        boolean skill = DelegatedSkillCommand.parse(prepared.instruction()).isPresent();
        // 스킬 맡기기는 사건을 받지 않으므로 실패하면 그 사이 저장된 시작 알림 줄을 찾아 본다
        Long systemBefore = skill ? latestSystemId(conversationId) : null;
        // 실행 줄을 만든 뒤 실패해도 그 실행을 줄에 적는다. 기억 판정이 그 실행을 예약 발화의 것으로 알아본다(single-chat-ui 설계 DECISION26).
        AtomicReference<Long> started = new AtomicReference<>();
        Consumer<ChatEvent> onEvent = event -> {
            if ("system".equals(event.type())) {
                noticed.set(true);
            } else if (ChatEvent.STARTED.equals(event.type()) && event.executionId() != null) {
                started.compareAndSet(null, event.executionId());
            }
            hub.publish(conversationId, event);
        };
        try {
            if (skill) {
                // 「/에이전트 이름 · 스킬」 은 대화 turn 없이 그 에이전트에게 맡긴다. 결과는 turn 잠금이 풀린 뒤 깨우기가 전한다(스펙 DECISION27).
                SkillDelegationRun delegated = skillDelegations.runScheduled(prepared.owner(), conversationId, notice, prepared.instruction(), prepared.tier());
                finishSafely(runId, delegated.executionId(), delegated.output(), delegated.status() == ExecutionStatus.CANCELLED,
                    delegated.status() == ExecutionStatus.FAILED);
                return;
            }
            ChatTurn turn = chat.runScheduledTurn(
                prepared.owner(),
                conversationId,
                handle,
                notice,
                prepared.instruction(),
                prepared.tier(),
                onEvent);
            finishSafely(runId, turn.executionId(), turn.assistantText(), turn.cancelled(), false);
        } catch (ApiException ex) {
            log.warn("예약 작업의 turn 이 실패했다 taskRunId={} code={}", runId, ex.code(), ex);
            hub.publish(conversationId, ChatEvent.error(ex.code().name(), ex.getMessage()));
            finishFailed(runId, noticed.get() || skill && noticeSaved(conversationId, systemBefore, notice), started.get());
        } catch (RuntimeException ex) {
            log.error("예약 작업의 turn 이 예외로 끝났다 taskRunId={}", runId, ex);
            hub.publish(conversationId, ChatEvent.error("INTERNAL_ERROR", "internal error"));
            finishFailed(runId, noticed.get() || skill && noticeSaved(conversationId, systemBefore, notice), started.get());
        } finally {
            turns.close(handle);
        }
    }


    /**
     * 도는 줄의 결과를 적고 알린다. 적지 못해도 예외를 올리지 않는다. 그 줄은 {@code RUNNING} 으로 남아 다음 기동의 정리가
     * 닫는다.
     *
     * <p>답 전체가 {@link #NOTHING_TO_REPORT} 면 「보고할 것 없음」 으로 닫는다. 기본 대화는 숨기지 않는다. 화면이 그 묶음을 한 줄로
     * 접는다.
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
                    run.fail(TaskRunReason.FAILED, executionId, now);
                } else if (cancelled) {
                    run.cancel(executionId, now);
                } else if (answer != null && NOTHING_TO_REPORT.equals(answer.strip())) {
                    run.succeedQuietly(executionId, now);
                } else {
                    run.succeed(executionId, now);
                }
                notices.announce(task, run);
            });
        } catch (RuntimeException ex) {
            log.warn("예약 작업의 발화 결과를 적지 못했다 taskRunId={}", runId, ex);
        }
    }


    /** 그 대화의 가장 최근 알림 줄 번호다. 없으면 0 이다. */
    private Long latestSystemId(Long conversationId) {
        return messages.findByConversationIdAndRoleOrderByIdDesc(conversationId, MessageRole.SYSTEM, PageRequest.of(0, 1)).stream()
            .map(ChatMessage::id).findFirst().orElse(0L);
    }


    /** {@code afterId} 뒤에 그 시작 알림 줄이 저장됐는가. 알림 줄 몇 개가 끼어들 수 있어 최근 몇 줄을 본다. */
    private boolean noticeSaved(Long conversationId, Long afterId, String notice) {
        return messages.findByConversationIdAndRoleOrderByIdDesc(conversationId, MessageRole.SYSTEM, PageRequest.of(0, 10)).stream()
            .anyMatch(message -> message.id() > afterId && notice.equals(message.content()));
    }


    /**
     * turn 이 실패한 줄을 닫는다. 기본 대화에 시작 알림 줄을 남기기 전에 실패했으면 대화를 지워 실패 알림이 작업을 가리키게 한다
     * (single-chat-ui 설계 DECISION28).
     */
    private void finishFailed(Long runId, boolean noticed, Long executionId) {
        if (!noticed) {
            try {
                transactions.executeWithoutResult(status -> runs.findByIdForUpdate(runId)
                    .filter(run -> run.status() == TaskRunStatus.RUNNING)
                    .ifPresent(TaskRun::forgetConversation));
            } catch (RuntimeException ex) {
                log.warn("실패한 예약 발화의 대화를 지우지 못했다 taskRunId={}", runId, ex);
            }
        }
        finishSafely(runId, executionId, null, false, true);
    }


    /**
     * 발화를 건너뛰어 알린다. 건너뛴 발화는 기본 대화에 남긴 것이 없어 대화를 지운다. 배포 전에 미리 만든 빈 작업 대화는 지운다.
     */
    private void skip(Task task, TaskRun run, TaskRunReason reason, Instant now) {
        if (run.conversationId() != null) {
            chat.discardEmptyTaskConversation(run.conversationId());
            run.forgetConversation();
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
        String instruction,
        ModelTier tier) {
    }
}
