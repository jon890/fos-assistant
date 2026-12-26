package com.bifos.assistant.task.application;

import com.bifos.assistant.task.domain.TaskSchedule;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.connector.briefing.application.BriefingConnections;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.shared.auth.CurrentUser;
import org.springframework.data.domain.Pageable;
import java.util.Objects;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.application.dto.BriefingSetting;
import com.bifos.assistant.task.application.dto.EvaluationBriefingRun;
import com.bifos.assistant.task.config.TaskProperties;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.TaskContents;
import com.bifos.assistant.task.infra.BriefingItems;
import com.bifos.assistant.task.infra.TaskRepository;
import com.bifos.assistant.task.infra.TaskRunRepository;
import com.bifos.assistant.user.application.port.FirstSignInListener;
import com.bifos.assistant.user.application.port.SignInRevocation;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사용자마다 하나인 아침 브리핑 일정({@code task.kind = BRIEFING})을 만들고 바꾼다(ADR-20261130 / morning-briefing).
 *
 * <p>규칙은 {@code docs/features/proactive/proactive/flow.md} 의 「아침 브리핑」 이 갖는다. 줄이 없는 사용자에게만 켜짐 07:00(서비스 시간대) 줄을 만든다.
 * 끈 사용자({@code PAUSED})는 다시 켜지 않는다. 첫 로그인과 Control Plane 기동 직후가 줄을 만드는 때다. SQL 로 채우지 않아 다음 예정
 * 시각 계산과 기본 비서 찾기가 이 클래스 한 곳에 있다. 사용자마다 하나는 생성 열의 유일 색인이 지킨다.
 *
 * <p>평가 전용 사용자는 정해 둔 일정에서 빠진다. 평가 실행이 {@link #fireEvaluationNow} 로 한 번씩 발화하고, 그 줄은 예정 시각이 비어
 * {@link TaskFiring} 이 고르지 않는다(docs/features/admin/scenario-checks/design.md 의 「외부 서비스와 브리핑」).
 *
 * <p>평가 시나리오의 작업 단계도 여기서 평가 사용자의 예약 작업 하나를 즉시 발화한다(같은 설계의 「사람 없는 실행의 셸 알림과 조용한 시간」). 작업 만들기와 발화 줄
 * 만들기를 나눠, 그 사이에 품질 모듈이 그 작업 번호에 넣을 시각을 등록한다. 발화 줄이 없으면 정기 시작기({@link TaskRunStarter#startQueued})가 고를 것이
 * 없으므로, 등록 전에 turn 이 돌아 실제 시각으로 보낼 시각이 정해지는 일이 없다. 시작과 상태 읽기는 브리핑 평가 발화와 같은 {@link TaskRunStarter#advanceOne}
 * 과 {@link #pollEvaluation} 이다.
 */
@Slf4j
@Service
@Order(100)
@RequiredArgsConstructor
public class BriefingSchedules implements FirstSignInListener {

    static final String DEFAULT_TIME = "07:00";
    static final String TITLE = "아침 브리핑";
    static final String EVALUATION_TURN_TITLE = "평가 실행 공간 확인";

    private final BriefingConnections connections;
    private final ServiceTimeProperties serviceTime;
    private final TaskRepository tasks;
    private final TaskRunRepository taskRuns;
    private final TaskRunStarter starter;
    private final AppUserRepository users;
    private final SignInRevocation revocation;
    private final PrimaryAgents primaryAgents;
    private final RoomConversations rooms;
    private final TransactionTemplate transactions;
    private final BackgroundTasks backgroundTasks;
    private final TaskProperties properties;
    private final TaskContents contents;
    private final BriefingItems items;
    private final Clock clock;


    /** 첫 로그인의 사용자 저장이 커밋된 뒤 브리핑 줄을 만든다. 실패해도 로그인을 막지 않는다. 다음 기동이 다시 만든다. */
    @Override
    public void onUserCreated(AppUser created, String email) {
        if (properties.briefingAutoCreate()) {
            ensureAfterCommit(created.id());
        }
    }


    /**
     * 지금 트랜잭션이 커밋된 뒤 백그라운드 작업의 새 트랜잭션에서 그 사용자의 브리핑 줄을 만든다. 트랜잭션이 없으면 곧바로 띄운다. 커밋 뒤 콜백
     * 안에서는 끝난 트랜잭션에 참여하게 되므로 그 자리에서 쓰지 않는다.
     */
    public void ensureAfterCommit(Long userId) {
        Runnable work = () -> {
            try {
                backgroundTasks.start("briefing-first-" + userId, () -> ensureQuietly(userId));
            } catch (RuntimeException ex) {
                log.warn("아침 브리핑 줄을 만드는 작업을 띄우지 못했다 userId={}", userId, ex);
            }
        };
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            work.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                work.run();
            }
        });
    }


    /** 기동 직후 한 번, 브리핑 줄이 없는 사용자에게 만든다. 기동을 막지 않게 백그라운드에서 돈다. */
    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        if (!properties.briefingAutoCreate()) {
            return;
        }
        try {
            backgroundTasks.start("briefing-ensure", this::ensureAll);
        } catch (RuntimeException ex) {
            log.warn("아침 브리핑 줄을 만드는 작업을 띄우지 못했다", ex);
        }
    }


    void ensureAll() {
        Set<Long> having = new HashSet<>(tasks.findOwnerIdsByKind(TaskKind.BRIEFING));
        for (AppUser user : users.findAll()) {
            if (!having.contains(user.id())) {
                ensureQuietly(user.id());
            }
        }
    }


    private void ensureQuietly(Long userId) {
        try {
            ensure(userId);
        } catch (RuntimeException ex) {
            log.warn("아침 브리핑 줄을 만들지 못했다 userId={}", userId, ex);
        }
    }


    /**
     * 그 사용자의 브리핑 줄을 돌려준다. 없으면 켜짐 07:00 줄을 만든다. 평가 전용 사용자, 허용 목록에서 꺼진 사용자, 기본 비서가 없는 사용자는
     * 만들지 않고 빈 값이다. 두 곳이 함께 만들면 유일 색인이 하나만 남기고 진 쪽은 남은 줄을 읽는다.
     */
    public Optional<Task> ensure(Long userId) {
        Optional<Task> existing = transactions.execute(status -> tasks.findFirstByOwnerUserIdAndKind(userId, TaskKind.BRIEFING));
        if (existing.isPresent()) {
            return existing;
        }
        try {
            return transactions.execute(status -> create(userId));
        } catch (DataIntegrityViolationException ex) {
            return transactions.execute(status -> tasks.findFirstByOwnerUserIdAndKind(userId, TaskKind.BRIEFING));
        }
    }


    private Optional<Task> create(Long userId) {
        AppUser user = users.findById(userId).orElse(null);
        if (user == null || user.evaluation() || revocation.revoked(user.email())) {
            return Optional.empty();
        }
        Optional<Agent> primary = primaryAgents.of(owner(user));
        if (primary.isEmpty()) {
            return Optional.empty();
        }
        Task task = Task.briefing(userId, primary.get().id(), TITLE);
        schedule(task, ProactiveScheduleService.parseTime(DEFAULT_TIME), clock.instant());
        task.changeMissedPolicy(MissedPolicy.SKIP);
        return Optional.of(tasks.saveAndFlush(task));
    }


    /** 요청자의 브리핑 설정이다. 줄이 없으면 만든 뒤 읽는다. 만들 수 없으면 {@code AGENT_NOT_FOUND} 다. */
    public BriefingSetting get(CurrentUser user) {
        return view(ensure(user.id()).orElseThrow(BriefingSchedules::unavailable));
    }


    /** 요청자의 브리핑 줄이 있게 한다. 줄이 없는 사용자는 지금 읽기처럼 만든 뒤 쓴다. 만들 수 없으면 {@code AGENT_NOT_FOUND} 다. */
    public void requireBriefing(CurrentUser user) {
        ensure(user.id()).orElseThrow(BriefingSchedules::unavailable);
    }


    /** 켜짐과 시각을 바꾸고 다음 예정 시각을 다시 계산한다. 작업 줄 잠금으로 발화와 순서를 정한다. */
    public BriefingSetting update(CurrentUser user, boolean enabled, String time) {
        LocalTime localTime = ProactiveScheduleService.parseTime(time);
        ensure(user.id()).orElseThrow(BriefingSchedules::unavailable);
        return transactions.execute(status -> {
            Task task = tasks.findByOwnerUserIdAndKindForUpdate(user.id(), TaskKind.BRIEFING)
                .orElseThrow(BriefingSchedules::unavailable);
            schedule(task, localTime, clock.instant());
            task.changeCheckEnabled(enabled);
            return view(tasks.save(task));
        });
    }


    /**
     * 브리핑 전체 지침을 바꾼다. 빈 글은 비우기다. 다른 작업의 지시문처럼 사용자 데이터 key 로 봉인한다. 작업 줄 잠금으로 일정 바꾸기와 발화와 순서를 정한다.
     *
     * @param requested null 이면 비우기다. 앞뒤 빈칸을 뺀 상한은 {@link Task#INSTRUCTION_MAX} 다
     */
    public BriefingSetting updateInstruction(CurrentUser user, String requested) {
        String instruction = guideText(requested, Task.INSTRUCTION_MAX);
        ensure(user.id()).orElseThrow(BriefingSchedules::unavailable);
        return transactions.execute(status -> {
            Task task = tasks.findByOwnerUserIdAndKindForUpdate(user.id(), TaskKind.BRIEFING)
                .orElseThrow(BriefingSchedules::unavailable);
            task.edit(task.agentId(), TITLE, instruction, task.conversationMode(), task.notifyPolicy());
            // 고친 글이 평문으로 flush 되기 전에 바로 암호화한다. 같은 트랜잭션이다
            contents.seal(task);
            return view(tasks.save(task));
        });
    }


    /** 요청자의 그 연결의 서비스 지침을 바꾼다. 요청자의 그 연결 행이 없으면 {@code CONNECTOR_NOT_FOUND} 다. 연결 상태는 보지 않는다. */
    public void updateConnectorInstruction(CurrentUser user, String connectorId, String requested) {
        String instruction = guideText(requested, BriefingItems.GUIDE_MAX);
        ensure(user.id()).orElseThrow(BriefingSchedules::unavailable);
        connections.requireOwned(user.id(), connectorId);
        items.updateConnectorGuide(user.id(), connectorId, instruction);
    }


    /** 앞뒤 빈칸을 뺀 지침 글이다. null 은 빈 글이다. 상한을 넘으면 {@code VALIDATION_FAILED} 다. */
    private static String guideText(String requested, int max) {
        String text = requested == null ? "" : requested.strip();
        if (text.length() > max) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "the briefing instruction is longer than " + max + " characters");
        }
        return text;
    }


    /**
     * 평가 전용 사용자의 아침 브리핑을 예정 시각을 기다리지 않고 한 번 발화한다. 그 사용자의 브리핑 줄을 켜고 예정 시각을 비운 뒤 지금 시각의 {@code QUEUED} 발화 줄을
     * 만들고, 정해 둔 발화와 같은 {@link TaskRunStarter} 의 시작으로 연다. 바쁘거나 배포 중이면 줄이 기다림으로 남아 {@link #pollEvaluation} 이나 다음
     * 간격이 다시 연다.
     *
     * @return 만든 발화 줄 번호
     * @throws IllegalArgumentException 평가 전용 사용자가 아니다
     */
    public Long fireEvaluationNow(Long userId) {
        Instant now = clock.instant();
        Long runId = transactions.execute(status -> queueEvaluation(userId, now));
        starter.advanceOne(runId, now);
        return runId;
    }


    private Long queueEvaluation(Long userId, Instant now) {
        AppUser user = users.findById(userId).filter(AppUser::evaluation)
            .orElseThrow(() -> new IllegalArgumentException("only the evaluation user can fire a briefing now"));
        // 잠금은 발화 줄 다음 작업 줄 순서다(TaskRunStarter). 앞 실행이 남긴 기다림 줄이 이번 가상 소식을 읽고 브리핑을 하나 더 남기지 않게 먼저 닫는다
        tasks.findFirstByOwnerUserIdAndKind(userId, TaskKind.BRIEFING).ifPresent(found -> skipQueued(found.id(), now));
        Task task = tasks.findByOwnerUserIdAndKindForUpdate(userId, TaskKind.BRIEFING).orElse(null);
        if (task == null) {
            Agent primary = primaryAgents.of(owner(user)).orElseThrow(BriefingSchedules::unavailable);
            task = Task.briefing(userId, primary.id(), TITLE);
            task.changeMissedPolicy(MissedPolicy.SKIP);
        }
        // 예정 시각을 비워 정해 둔 발화가 평가 사용자의 브리핑을 고르지 않게 한다
        task.reschedule(TriggerType.CRON, ProactiveScheduleService.cron(ProactiveScheduleService.parseTime(DEFAULT_TIME)), null, null);
        task.changeCheckEnabled(true);
        Task saved = tasks.saveAndFlush(task);
        tasks.markEvaluation(saved.id());
        return taskRuns.saveAndFlush(TaskRun.queued(saved.id(), userId, now, now)).id();
    }


    /**
     * 평가 발화 줄의 지금 상태다. 기다리는 줄은 다시 열어 보고, 도는 줄은 끝난 살펴보기의 결과를 회복해 정해 둔 간격을 기다리지 않는다. 시작과 회복은 정해 둔
     * 간격과 같은 코드다.
     */
    public Optional<EvaluationBriefingRun> pollEvaluation(Long runId) {
        Instant now = clock.instant();
        Optional<TaskRun> found = transactions.execute(status -> taskRuns.findById(runId));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        if (!EvaluationBriefingRun.of(found.get()).ended()) {
            starter.advanceOne(runId, now);
        }
        return transactions.execute(status -> taskRuns.findById(runId)).map(EvaluationBriefingRun::of);
    }


    /** 평가 전용 사용자의 브리핑 줄을 끄고 남은 기다림 줄을 건너뜀으로 닫는다. 평가 사용자가 아니거나 줄이 없으면 아무것도 하지 않는다. */
    public void pauseEvaluation(Long userId) {
        Instant now = clock.instant();
        transactions.executeWithoutResult(status -> {
            if (users.findById(userId).filter(AppUser::evaluation).isEmpty()) {
                return;
            }
            // 잠금은 발화 줄 다음 작업 줄 순서다(TaskRunStarter)
            tasks.findFirstByOwnerUserIdAndKind(userId, TaskKind.BRIEFING).ifPresent(found -> skipQueued(found.id(), now));
            tasks.findByOwnerUserIdAndKindForUpdate(userId, TaskKind.BRIEFING).ifPresent(task -> task.changeCheckEnabled(false));
        });
    }


    /**
     * 평가 전용 사용자 소유의 {@code TURN} 작업 하나를 만들고 번호를 돌려준다. 발화 줄은 만들지 않는다. 예정 시각을 비워 정해 둔 발화가 고르지 않게 하고, 알림
     * 설정은 {@code NEVER} 로 두어 완료 알림 없이 셸 사용 알림만 남게 한다. 결과를 쌓을 대화는 그 사용자의 기본 대화로 미리 적는다.
     *
     * @param prompt 모델에 줄 지시. 실행기가 명령으로 돌리지 않는다
     * @throws IllegalArgumentException 평가 전용 사용자가 아니다
     */
    public Long prepareEvaluationTurn(Long userId, String prompt) {
        return transactions.execute(status -> {
            AppUser user = evaluationTaskOwner(userId);
            CurrentUser owner = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
            Agent primary = primaryAgents.of(owner)
                .orElseThrow(() -> new ApiException(ErrorCode.AGENT_NOT_FOUND, "the evaluation user has no primary assistant"));
            Conversation room = rooms.findOrCreate(owner);
            Task task = Task.create(userId, primary.id(), EVALUATION_TURN_TITLE, Objects.requireNonNull(prompt, "prompt"), ConversationMode.SINGLE, NotifyPolicy.NEVER);
            task.presetConversation(room.id());
            task.reschedule(TriggerType.CRON, ProactiveScheduleService.cron(LocalTime.of(7, 0)), null, null);
            task.changeMissedPolicy(MissedPolicy.SKIP);
            Long taskId = tasks.saveAndFlush(task).id();
            tasks.markEvaluation(taskId);
            return taskId;
        });
    }


    /**
     * 그 평가 작업의 발화 줄을 지금 시각으로 만들고 정해 둔 발화와 같은 시작으로 연다. 바쁘거나 배포 중이면 줄이 기다림으로 남아
     * {@link #pollEvaluation} 이나 다음 간격이 다시 연다.
     *
     * @return 만든 발화 줄 번호
     * @throws IllegalArgumentException 평가 전용 사용자의 보관하지 않은 {@code TURN} 작업이 아니다
     */
    public Long fireEvaluationTurn(Long taskId) {
        Instant now = clock.instant();
        Long runId = transactions.execute(status -> {
            Task task = tasks.findById(taskId).filter(found -> found.kind() == TaskKind.TURN && !found.archived())
                .orElseThrow(() -> new IllegalArgumentException("no evaluation task to fire"));
            evaluationTaskOwner(task.ownerUserId());
            return taskRuns.saveAndFlush(TaskRun.queued(task.id(), task.ownerUserId(), now, now)).id();
        });
        starter.advanceOne(runId, now);
        return runId;
    }


    /** 그 평가 작업의 남은 기다림 줄을 건너뜀으로 닫고 작업을 보관한다. 평가 사용자의 작업이 아니면 아무것도 하지 않는다. */
    public void archiveEvaluationTurn(Long taskId) {
        Instant now = clock.instant();
        transactions.executeWithoutResult(status -> tasks.findById(taskId)
            .filter(task -> task.kind() == TaskKind.TURN)
            .filter(task -> users.findById(task.ownerUserId()).filter(AppUser::evaluation).isPresent())
            .ifPresent(task -> {
                taskRuns.skipQueuedOfTask(task.id(), TaskRunStatus.QUEUED, TaskRunStatus.SKIPPED, TaskRunReason.PAUSED,
                    now.truncatedTo(ChronoUnit.MICROS));
                tasks.findByIdForUpdate(task.id()).ifPresent(locked -> locked.archive(now));
            }));
    }


    /**
     * 평가 사용자의 그 대화에 결과를 쌓도록 미리 적힌 {@code TURN} 작업 가운데 {@code [from, to)} 에 만든 작업의 발화 루트 실행 번호다. 재기동 정리가 그
     * 실행을 가리키는 알림만 지울 때 쓴다. 보관한 작업도 든다.
     *
     * @param to 끝 시각. null 이면 끝이 없다
     */
    public List<Long> turnRoots(Long userId, Long conversationId, Instant from, Instant to) {
        return transactions.execute(status -> {
            if (users.findById(userId).filter(AppUser::evaluation).isEmpty()) {
                return List.<Long>of();
            }
            return tasks.findByOwnerUserIdAndKindAndConversationId(userId, TaskKind.TURN, conversationId).stream()
                .filter(task -> task.createdAt() != null && !task.createdAt().isBefore(from) && (to == null || task.createdAt().isBefore(to)))
                .flatMap(task -> taskRuns.findByTaskIdOrderByScheduledForDescIdDesc(task.id(), Pageable.unpaged()).stream())
                .map(TaskRun::executionId)
                .filter(Objects::nonNull)
                .toList();
        });
    }


    private AppUser evaluationTaskOwner(Long userId) {
        return users.findById(userId).filter(AppUser::evaluation)
            .orElseThrow(() -> new IllegalArgumentException("only the evaluation user can fire an evaluation task"));
    }


    /** 그 작업의 기다리는 발화 줄을 {@code PAUSED} 로 건너뛴다. 조건부 UPDATE 라 그 사이 시작된 줄은 그대로 둔다. 부르는 쪽의 트랜잭션 안에서 돈다. */
    private void skipQueued(Long taskId, Instant now) {
        taskRuns.skipQueuedOfTask(taskId, TaskRunStatus.QUEUED, TaskRunStatus.SKIPPED, TaskRunReason.PAUSED, now.truncatedTo(ChronoUnit.MICROS));
    }


    private void schedule(Task task, LocalTime time, Instant now) {
        String cron = ProactiveScheduleService.cron(time);
        task.reschedule(TriggerType.CRON, cron, null, TaskSchedule.nextAfter(TaskSchedule.parseCron(cron), serviceTime.zone(), now));
    }


    private BriefingSetting view(Task task) {
        boolean enabled = task.state() == TaskState.ACTIVE;
        return new BriefingSetting(enabled, ProactiveScheduleService.timeOf(task), enabled ? task.nextFireAt() : null, userGuide(task));
    }


    /** 브리핑 줄의 전체 지침이다. 비었거나 풀지 못했으면 null 이다. */
    static String userGuide(Task task) {
        String instruction = task.instruction();
        return instruction == null || instruction.isBlank() || Task.UNREADABLE_CONTENT.equals(instruction) ? null : instruction;
    }


    private static CurrentUser owner(AppUser user) {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private static ApiException unavailable() {
        return new ApiException(ErrorCode.AGENT_NOT_FOUND, "this user has no primary assistant for the morning briefing");
    }


    public void updateConnector(long userId, String connectorId, boolean enabled) {
        connections.update(userId, connectorId, enabled);
    }


    public BriefingSetting withConnectors(long userId, BriefingSetting schedule) {
        Optional<Task> briefing = transactions.execute(status -> tasks.findFirstByOwnerUserIdAndKind(userId, TaskKind.BRIEFING));
        Optional<Map<String, String>> guides = briefing.map(items::connectorGuides).orElseGet(() -> Optional.of(Map.of()));
        List<BriefingSetting.Connector> rows = connections.catalog().map(catalog -> connections.ready(userId).stream()
            .filter(connection -> catalog.containsKey(connection.connectorId()))
            .map(connection -> row(connection, catalog.get(connection.connectorId()),
                guides.map(found -> found.getOrDefault(connection.connectorId(), "")).orElse(null)))
            .sorted(Comparator.comparing(BriefingSetting.Connector::title).thenComparing(BriefingSetting.Connector::connectorId))
            .toList()).orElse(null);
        // 웹 서비스는 더한 순서다. 칸을 풀지 못하면 null 이다
        List<BriefingSetting.WebService> web = briefing.map(items::webServices).orElseGet(() -> Optional.of(List.of()))
            .map(found -> found.stream()
                .map(each -> new BriefingSetting.WebService(each.id(), each.name(), each.url(), each.read(), each.enabled(), each.loginRequired()))
                .toList())
            .orElse(null);
        return new BriefingSetting(schedule.enabled(), schedule.time(), schedule.nextFireAt(), schedule.instruction(), rows, web);
    }


    private static BriefingSetting.Connector row(ConnectorConnection connection, ConnectorManifest manifest, String instruction) {
        String tool = manifest.briefing() == null ? null : manifest.briefing().tool();
        String summary = manifest.tools().stream()
            .filter(each -> each.name().equals(tool))
            .findFirst().map(ConnectorTool::summary).orElse(null);
        return new BriefingSetting.Connector(manifest.id(), manifest.title(), summary, connection.briefingEnabled(), instruction);
    }
}
