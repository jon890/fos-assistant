package com.bifos.assistant.task.application;

import com.bifos.assistant.context.domain.DirectedWriting;
import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaDecision;
import com.bifos.assistant.chat.modelchoice.domain.SharedQuotaExhaustedException;
import com.bifos.assistant.task.directedwrite.application.service.DirectedWriteReader;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.task.config.TaskProperties;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.dto.ChatTurn;
import com.bifos.assistant.chat.turn.application.dto.DelegatedSkillCommand;
import com.bifos.assistant.chat.turn.application.dto.SkillCommand;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.orchestration.work.application.SkillDelegations;
import com.bifos.assistant.orchestration.work.application.dto.SkillDelegationRun;
import com.bifos.assistant.proactive.check.application.ProactiveCheckService;
import com.bifos.assistant.proactive.check.application.dto.WatchContext;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.application.dto.ConnectorTaskRoute;
import com.bifos.assistant.task.application.dto.ConnectorTaskRoute.Kind;
import com.bifos.assistant.task.domain.ConnectorOrigin;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import com.bifos.assistant.user.application.port.SignInRevocation;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@code QUEUED} 발화를 작업 주인의 기본 대화 turn 으로 연다(ADR-076, ADR-20261130 / room-results).
 *
 * <p>규칙은 {@code docs/features/proactive/schedule/flow.md} 의 「시작」 이 갖는다. 상태 판정과 건너뛰기와 대화 준비는 줄을 잠그고 다시 읽는 짧은
 * 트랜잭션이다. turn 은 그 밖에서 가상 스레드로 돌고, 위임 결과를 전하는 자동 turn 과 같은 모양이다
 * ({@code DelegationWakeService}). 예약 turn 은 바깥 서비스를 보기만 하고, 사용자가 정한 지시가 시킨
 * 되돌릴 수 있는 쓰기만 묻지 않고 한다({@link DirectedWriteReader}).
 *
 * <p>잠금은 {@link TurnCancellation} 의 메모리 맵처럼 서버 하나를 전제로 한다. DB 줄은 {@code task_run} 다음 {@code task} 순서로 잠근다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TaskRunStarter {

    /** 답 전체가 이 표시면 그 발화는 알릴 것 없이 끝난다. 앞뒤 공백만 무시하고 대소문자는 가린다. */
    static final String NOTHING_TO_REPORT = "[SILENT]";

    private final ServiceTimeProperties serviceTime;
    private final TaskRunRepository runs;
    private final TaskRepository tasks;
    private final AppUserRepository users;
    private final SignInRevocation revocation;
    private final AgentService agents;
    private final RoomConversations rooms;
    private final ChatService chat;
    private final SkillDelegations skillDelegations;
    private final TurnCancellation turns;
    private final ConversationEventHub hub;
    private final TaskNotices notices;
    private final ProactiveScheduleService schedules;
    private final ProactiveCheckService proactiveChecks;
    private final TaskCheckRuns checkRuns;
    private final PrimaryAgents primaryAgents;
    private final BriefingTargets briefings;
    private final TaskProperties properties;
    private final TransactionTemplate transactions;
    private final BackgroundTasks backgroundTasks;
    private final TaskRunFinisher finisher;
    private final ConnectorScheduledTasks routes;
    private final DeployIntake intake;
    private final DirectedWriteReader directedWrites;


    /**
     * {@code QUEUED} 줄을 예정 시각 순으로 열어 본다. 한 줄의 실패는 그 줄에서 멈추고 다음 줄로 간다.
     *
     * <p>{@link #advanceOne} 과 같은 잠금으로 돌아 정해 둔 간격과 평가 실행이 같은 줄을 함께 열지 않는다. 서버 하나를 전제로 한다.
     *
     * @return turn 을 연 줄 수
     */
    public synchronized int startQueued(Instant now) {
        recoverChecks(now);
        int started = 0;
        for (TaskRun run : runs.findByStatusOrderByScheduledForAscIdAsc(TaskRunStatus.QUEUED)) {
            Boolean opened = admitAndStart(run.id(), now);
            if (opened == null) {
                break;
            }
            started += opened ? 1 : 0;
        }
        return started;
    }


    /**
     * 발화 줄 하나만 {@link #startQueued} 와 같은 회복과 시작으로 지금 진행한다. 평가 실행의 즉시 발화가 정해 둔 간격을 기다리지 않게 쓴다. 끝난 살펴보기는 결과를
     * 회복하고, 기다리는 줄은 열어 본다. 열지 못하면 {@code QUEUED} 로 남는다.
     */
    public synchronized void advanceOne(Long runId, Instant now) {
        transactions.executeWithoutResult(status -> recoverCheck(runId, now));
        admitAndStart(runId, now);
    }


    /**
     * 배포 중에는 줄을 QUEUED 로 두고 시작만 미룬다(무중단 배포 스펙 REQ2). 입장권은 줄을 RUNNING 으로 적거나 turn 잠금을 잡을 때까지 쥔다.
     *
     * @return 입장하지 못했으면 null, 열다 실패하면 로그를 남기고 false
     */
    private Boolean admitAndStart(Long runId, Instant now) {
        Optional<Admission> admitted = intake.admitAuto();
        if (admitted.isEmpty()) {
            return null;
        }
        try (Admission admission = admitted.get()) {
            return start(runId, now);
        } catch (RuntimeException ex) {
            log.warn("예약 작업의 발화를 열지 못했다 taskRunId={}", runId, ex);
            return false;
        }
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
        if (prepared.kind() == TaskKind.CHECK || prepared.kind() == TaskKind.WATCH) {
            return startCheck(runId, prepared, now);
        }
        if (prepared.kind() == TaskKind.BRIEFING) {
            return briefings.start(prepared.owner(),
                (checkId, conversationId) -> Boolean.TRUE.equals(
                    transactions.execute(status -> markCheckRunning(runId, checkId, conversationId, now))),
                reason -> skipCheck(runId, reason, now),
                resetsAt -> skipForQuota(runId, resetsAt, now));
        }
        // 연결이 만든 작업은 그 연결의 바인딩으로 맡을 곳을 정한다. 카탈로그 읽기라 줄 잠금 트랜잭션 밖이다(spending-review 설계 「발화」).
        ConnectorTaskRoute route = prepared.connector() == null ? null
            : routes.route(prepared.owner(), prepared.connector().connectorId(), prepared.connector().taskKey()).orElse(null);
        if (route != null && (route.kind() == Kind.UNAVAILABLE || route.kind() == Kind.FAILED)) {
            skipCheck(runId, route.kind() == Kind.FAILED ? TaskRunReason.FAILED : TaskRunReason.AGENT_UNAVAILABLE, now);
            return false;
        }
        boolean delegated = route == null ? DelegatedSkillCommand.parse(prepared.instruction()).isPresent() : route.kind() == Kind.DELEGATE;
        TurnHandle handle;
        try {
            // 「/에이전트 · 스킬」 과 연결이 만든 작업의 맡기기는 맡긴 실행 줄이 사용자 한도를 세므로 대화 잠금만 잡는다.
            handle = delegated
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
            // 이번 발화의 시작 시각은 markRunning 이 적은 시각이다. 입력 끝의 두 줄은 Hermes 입력에만 넣는다.
            // 직전 발화 조회가 실패해도 발화를 닫고 대화 잠금을 돌려주도록 이 try 안에서 읽는다.
            String suffix = route == null ? null : routes.timeLines(
                prepared.owner().id(), prepared.connector().connectorId(), prepared.taskId(), runId, now.truncatedTo(ChronoUnit.MICROS),
                prepared.zone());
            backgroundTasks.start("task-run-" + runId, () -> runTurn(runId, prepared, handle, route, suffix));
        } catch (RuntimeException | Error ex) {
            log.warn("예약 작업의 실행 시각을 읽지 못했거나 turn 스레드를 띄우지 못했다 taskRunId={}", runId, ex);
            finisher.finishSafely(runId, null, null, false, true);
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
        // 깨우기 작업은 그 작업의 에이전트로, 지켜보기는 지금의 기본 비서로, 예약 작업은 기본 대화의 에이전트(기본 비서)로 돈다. 전문 에이전트로 만든 작업도 같다.
        // 아침 브리핑은 발화 때 기본 비서를 다시 찾는다(BriefingTargets).
        boolean briefing = task.kind() == TaskKind.BRIEFING;
        Optional<Conversation> room = task.kind() == TaskKind.TURN ? roomOf(owner) : Optional.empty();
        Long agentId = switch (task.kind()) {
            case CHECK -> task.agentId();
            case WATCH -> primaryAgents.of(owner).map(Agent::id).orElse(null);
            default -> room.map(Conversation::agentId).orElse(null);
        };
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
            return new Prepared(owner, null, task.kind(), null, task.title(), null, task.modelTier(), null, task.id(), serviceTime.zone(),
                task.evaluation(), null);
        }
        Long conversationId = room.map(conversation -> conversationFor(run, conversation)).orElse(null);
        return new Prepared(
            owner, agent.get().code(), task.kind(), conversationId, task.title(), task.instruction(), task.modelTier(),
            task.connectorOrigin(), task.id(), serviceTime.zone(), task.evaluation(), task.lastBeforeEnd(run.scheduledFor()) ? task.endDate() : null);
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


    /** 깨우기 작업은 점검 대화에서 {@code SCHEDULED} 살펴보기를, 지켜보기는 {@code WATCH} 살펴보기를 연다. 일반 예약 대화는 열지 않는다. */
    private boolean startCheck(Long runId, Prepared prepared, Instant now) {
        try {
            boolean watch = prepared.kind() == TaskKind.WATCH;
            if (!watch && !schedules.schedulingAvailable(prepared.owner(), prepared.agentCode())) {
                skipCheck(runId, TaskRunReason.AGENT_UNAVAILABLE, now);
                return false;
            }
            // 판정 plugin 이 없으면 읽기만 하는 경계가 걸리지 않는다. 아침 브리핑처럼 Hermes 를 부르기 전에 닫는다
            if (watch && !briefings.guarded(agents.requireStartable(prepared.owner(), prepared.agentCode()))) {
                skipCheck(runId, TaskRunReason.BLOCKED, now);
                return false;
            }
            Consumer<ProactiveCheck> link = check -> {
                Boolean marked = transactions.execute(
                    status -> markCheckRunning(runId, check.id(), check.conversationId(), now));
                if (!Boolean.TRUE.equals(marked)) {
                    throw new IllegalStateException("scheduled proactive check could not link its task run");
                }
            };
            if (watch) {
                WatchContext context = transactions.execute(status -> checkRuns.context(prepared.owner().id(), prepared.taskId()));
                proactiveChecks.startWatch(prepared.owner(), prepared.agentCode(), context, prepared.evaluation(), link);
            } else {
                proactiveChecks.startScheduled(prepared.owner(), prepared.agentCode(), prepared.evaluation(), link);
            }
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.USER_BUSY || ex.code() == ErrorCode.CONVERSATION_BUSY) {
                return false;
            }
            if (ex instanceof SharedQuotaExhaustedException quota) {
                skipForQuota(runId, quota.resetsAt(), now);
            } else {
                skipCheck(runId, TaskRunReason.AGENT_UNAVAILABLE, now);
            }
            return false;
        }
        return true;
    }


    /** 끝난 살펴보기의 루트 실행과 결과를 {@code task_run} 에 회복한다. 재기동 뒤에도 다음 tick 이 다시 맞춘다. */
    synchronized void closeEndedChecks(Instant now) {
        recoverChecks(now);
    }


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
        if (run != null && run.status() == TaskRunStatus.RUNNING) {
            checkRuns.close(run, now);
        }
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


    /** 주인의 하루 한도가 다해 열지 못한 발화를 건너뛰고 알린다. {@code resetsAt} 은 멈추게 한 판정이 본 한도가 다시 채워지는 때다. */
    private void skipForQuota(Long runId, Instant resetsAt, Instant now) {
        transactions.executeWithoutResult(status -> {
            TaskRun run = runs.findByIdForUpdate(runId).orElse(null);
            if (run == null || run.status() != TaskRunStatus.QUEUED) {
                return;
            }
            // 함께 건너뛴 발화가 하루 하나인 알림을 둘 만들지 않게, 알림을 읽기 전에 주인을 잠근다
            users.findByIdForUpdate(run.ownerUserId());
            Task task = tasks.findById(run.taskId()).orElseThrow();
            skip(task, run, TaskRunReason.SHARED_QUOTA_EXHAUSTED, now);
            notices.announceQuotaSkip(task, resetsAt);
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


    /**
     * turn 을 돌리고 결과를 적은 뒤 잠금을 푼다. 결과를 잠금을 풀기 전에 적는다.
     *
     * @param route 연결이 만든 작업의 맡을 곳. 보통 작업이면 null 이다. 그때 지시는 스킬 커맨드로 다시 읽지 않는다
     * @param suffix Hermes 입력 끝에만 붙이는 실행 시각 두 줄. 보통 작업이면 null 이다
     */
    private void runTurn(Long runId, Prepared prepared, TurnHandle handle, ConnectorTaskRoute route, String suffix) {
        Long conversationId = prepared.conversationId();
        // 시작 알림 줄을 남겼는가. 남기기 전에 실패한 발화는 기본 대화에 남긴 것이 없어 실패 알림이 작업으로 데려간다.
        AtomicBoolean noticed = new AtomicBoolean();
        String notice = prepared.lastUntil() == null ? "예약 작업 「" + prepared.title() + "」 을 시작했어요"
            : "예약 작업 「" + prepared.title() + "」 의 마지막 실행을 시작했어요. " + prepared.lastUntil().getMonthValue() + "월 "
                + prepared.lastUntil().getDayOfMonth() + "일까지라 다음에는 하지 않아요";
        boolean skill = route == null ? DelegatedSkillCommand.parse(prepared.instruction()).isPresent() : route.kind() == Kind.DELEGATE;
        // 스킬 맡기기는 사건을 받지 않으므로 실패하면 그 사이 저장된 시작 알림 줄을 찾아 본다
        Long systemBefore = skill ? finisher.latestSystemId(conversationId) : null;
        // 실행 줄을 만든 뒤 실패해도 그 실행을 줄에 적는다. 기억 판정이 그 실행을 예약 발화의 것으로 알아본다(single-chat-ui 설계 DECISION26).
        AtomicReference<Long> started = new AtomicReference<>();
        Consumer<ChatEvent> onEvent = event -> {
            if ("system".equals(event.type())) {
                noticed.set(true);
            } else if (ChatEvent.STARTED.equals(event.type()) && event.executionId() != null) {
                if (started.compareAndSet(null, event.executionId())) {
                    recordExecution(runId, event.executionId());
                }
            }
            hub.publish(conversationId, event);
        };
        try {
            if (skill) {
                // 「/에이전트 이름 · 스킬」 은 대화 turn 없이 그 에이전트에게 맡긴다. 결과는 turn 잠금이 풀린 뒤 깨우기가 전한다(스펙 DECISION27).
                SkillDelegationRun delegated = route == null
                    ? skillDelegations.runScheduled(prepared.owner(), conversationId, notice, prepared.instruction(), prepared.tier(),
                        prepared.evaluation())
                    : skillDelegations.runScheduledOn(prepared.owner(), conversationId, notice, route.agent(), route.skill(), prepared.instruction(),
                        new SkillCommand(route.skill(), prepared.instruction().strip()).hermesInput() + suffix, prepared.tier(), prepared.evaluation());
                finisher.finishSafely(runId, delegated.executionId(), delegated.output(), null, delegated.status() == ExecutionStatus.CANCELLED,
                    delegated.status() == ExecutionStatus.FAILED, delegated.asked());
                return;
            }
            // 기본 비서에만 붙은 배포 전 연결은 사람이 보낸 스킬 커맨드와 같은 길로 선언한 스킬을 부른다
            String question = route == null ? prepared.instruction() : "/" + route.skill() + " " + prepared.instruction();
            // 거절될 발화가 쓰기 판단 실행을 만들지 않게 그 앞에서 하루 한도를 본다
            SharedQuotaDecision quota = chat.judgeScheduledQuota(prepared.owner(), conversationId, prepared.tier(), prepared.evaluation());
            // 시킨 쓰기는 바깥 글을 읽기 전에 정한다. 연결이 만든 작업은 사용자가 적은 지시가 아니다
            DirectedWriting writes = prepared.connector() == null
                ? directedWrites.read(prepared.owner(), runId, prepared.instruction(), prepared.evaluation())
                : DirectedWriting.NONE;
            ChatTurn turn = chat.runScheduledTurn(
                prepared.owner(), conversationId, handle, question,
                new TurnIntent.Scheduled(notice, prepared.tier(), suffix, prepared.connector() == null, prepared.evaluation(), writes, quota), onEvent);
            finisher.finishSafely(runId, turn.executionId(), turn.assistantText(), turn.noticeSummary(), turn.cancelled(), false, false);
        } catch (ApiException ex) {
            boolean saved = noticed.get() || skill && finisher.noticeSaved(conversationId, systemBefore, notice);
            if (ex instanceof SharedQuotaExhaustedException quota && !saved) {
                log.info("주인의 하루 한도가 다해 예약 작업의 발화를 건너뛴다 taskRunId={}", runId);
                finisher.finishQuotaSkipped(runId, quota.resetsAt());
                return;
            }
            log.warn("예약 작업의 turn 이 실패했다 taskRunId={} code={}", runId, ex.code(), ex);
            hub.publish(conversationId, ChatEvent.error(ex.code().name(), ex.getMessage()));
            finisher.finishFailed(runId, saved, started.get());
        } catch (RuntimeException ex) {
            log.error("예약 작업의 turn 이 예외로 끝났다 taskRunId={}", runId, ex);
            hub.publish(conversationId, ChatEvent.error("INTERNAL_ERROR", "internal error"));
            finisher.finishFailed(runId, noticed.get() || skill && finisher.noticeSaved(conversationId, systemBefore, notice), started.get());
        } finally {
            turns.close(handle);
        }
    }


    /** 도는 turn 의 도구 판정이 이 실행을 예약 작업으로 알아보고, 그 실행이 만든 할 일에 작업의 시작 글을 붙이게 적는다. 적지 못해도 turn 은 잇는다. 그 실행은 지난 대화를 읽지 못하고 할 일에 시작 글이 붙지 않는다. */
    private void recordExecution(Long runId, Long executionId) {
        try {
            transactions.executeWithoutResult(status -> runs.recordExecution(runId, executionId, TaskRunStatus.RUNNING));
        } catch (RuntimeException ex) {
            log.warn("예약 발화의 실행 번호를 적지 못했다 taskRunId={}", runId, ex);
        }
    }


    /**
     * 발화를 건너뛰어 알린다. 건너뛴 발화는 기본 대화에 남긴 것이 없어 대화를 지운다. 배포 전에 미리 만든 빈 작업 대화는 지운다.
     */
    private void skip(Task task, TaskRun run, TaskRunReason reason, Instant now) {
        if (run.conversationId() != null) {
            chat.discardEmptyTaskConversation(run.conversationId());
            run.forgetConversation();
        }
        if (reason == TaskRunReason.FAILED) {
            // 연결이 만든 작업의 카탈로그를 읽지 못했다. 열지 않고 실패로 닫는다
            run.fail(reason, now);
        } else {
            run.skip(reason, now);
        }
        notices.announce(task, run);
    }


    /**
     * 열 준비가 끝난 줄이다. turn 스레드가 받는다.
     *
     * @param lastUntil 종료일까지의 마지막 발화면 그 종료일. 아니면 null
     */
    private record Prepared(
        CurrentUser owner,
        String agentCode,
        TaskKind kind,
        Long conversationId,
        String title,
        String instruction,
        ModelTier tier,
        ConnectorOrigin connector,
        Long taskId,
        ZoneId zone,
        boolean evaluation,
        LocalDate lastUntil) {
    }
}
