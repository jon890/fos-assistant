package com.bifos.assistant.task.application;

import com.bifos.assistant.shared.util.HiddenCharacters;
import com.bifos.assistant.task.domain.TaskSchedule;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.task.config.TaskProperties;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.application.ConversationPublicIdLookup;
import com.bifos.assistant.chat.turn.application.dto.DelegatedSkillCommand;
import com.bifos.assistant.chat.turn.application.dto.SkillCommand;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.skill.library.application.service.SkillCommandCatalog;
import com.bifos.assistant.task.application.dto.ScheduleInput;
import com.bifos.assistant.task.application.dto.TaskDetail;
import com.bifos.assistant.task.application.dto.TaskInput;
import com.bifos.assistant.task.application.dto.TaskOverview;
import com.bifos.assistant.task.application.dto.TaskRunDetail;
import com.bifos.assistant.task.domain.DailyRuns;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.WriteTarget;
import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.task.domain.type.InstructionSource;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.TaskContents;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 예약 작업을 만들고 고치고 멈추고 지운다(ADR-076, ADR-079).
 *
 * <p>계약은 {@code docs/features/proactive/schedule/flow.md} 의 「작업」, 「시각」, 「API(예약 작업)」 가 갖는다. 로그인한 사용자 자신의 작업만 다룬다. 남의
 * 작업, 없는 작업, 지운 작업은 같은 {@code TASK_NOT_FOUND} 다. 모든 시각은 주입받은 {@link Clock} 에서 나온다.
 */
@Service
@RequiredArgsConstructor
public class TaskService {

    /** 발화 기록 한 번에 읽는 상한이다. */
    public static final int MAX_RUNS = 100;

    /** 저장하는 종료일의 끝이다. DB 의 {@code DATE} 가 담는 가장 늦은 날이다. */
    private static final LocalDate LAST_END_DATE = LocalDate.of(9999, 12, 31);

    private static final String NOT_FOUND_MESSAGE = "this task does not exist";

    private final ServiceTimeProperties serviceTime;
    private final TaskRepository tasks;
    private final TaskRunRepository runs;
    private final AppUserRepository users;
    private final AgentService agents;
    private final PrimaryAgents primaryAgents;
    private final SkillCommandCatalog skillCommands;
    private final ConversationPublicIdLookup conversations;
    private final TaskProperties properties;
    private final TaskContents contents;
    private final TaskCheckRuns checkRuns;
    private final Clock clock;


    /**
     * 작업과 그 시각을 한 트랜잭션에 저장한다.
     *
     * <p>주인 행을 잠그고 센다. 동시에 두 요청이 와도 보관하지 않은 작업이 상한을 넘지 않는다. 사용자가 정한 지시로 적지 않는다. 화면은
     * {@link #createOnScreen} 을 부른다.
     */
    @Transactional
    public TaskDetail create(CurrentUser user, TaskInput input) {
        return create(user, input, null);
    }


    /**
     * 작업을 만들고, 대화가 주어지면 {@code SINGLE} 작업의 결과를 그 대화에 쌓게 한다. 검사는 {@link #create(CurrentUser, TaskInput)} 와 같다.
     *
     * @param conversationId 결과를 쌓을 요청자의 대화. 없으면 null
     */
    @Transactional
    public TaskDetail create(CurrentUser user, TaskInput input, Long conversationId) {
        return create(user, input, conversationId, null, null, List.of(), InstructionSource.ASSISTANT, false);
    }


    /** 사용자가 작업 화면에서 만든다. 지시를 사용자가 정한 것으로 적는다. */
    @Transactional
    public TaskDetail createOnScreen(CurrentUser user, TaskInput input) {
        return create(user, input, null, null, null, List.of(), InstructionSource.SCREEN, false);
    }


    /**
     * 대화에서 작업을 만들며 할 일의 시작 글(docs/features/connectors/card-statement/design.md 의 「할 일에서 시작하기」)과 묻지 않고 써도 되는 곳을 함께
     * 저장한다. 시작 글을 저장해도 되는 실행인지는 부르는 쪽이 판정한다.
     *
     * @param startText 이 작업의 발화가 처음 만든 할 일에 붙일 글. 없으면 null
     * @param target 묻지 않고 써도 되는 곳. 없으면 null
     * @param requestMessageIds 대화에서 적은 지시의 근거가 되는 사용자 메시지 번호. 부르는 쪽이 확인했다. 없으면 빈 목록
     * @param source 지시를 저장하는 쪽
     * @param evaluation 만드는 실행이 품질 평가인가. 참이면 이 작업의 발화를 하루 한도에서 뺀다
     */
    @Transactional
    public TaskDetail createInConversation(CurrentUser user, TaskInput input, String startText, WriteTarget target, List<Long> requestMessageIds,
        InstructionSource source, boolean evaluation) {
        return create(user, input, null, startText, target, requestMessageIds, source, evaluation);
    }


    private TaskDetail create(CurrentUser user, TaskInput input, Long conversationId, String startText, WriteTarget target,
        List<Long> requestMessageIds, InstructionSource source, boolean evaluation) {
        requireVisible(input.instruction());
        requireVisible(target);
        Instant now = clock.instant();
        lockForNewTask(user);
        Agent agent = requirePrimary(user);
        requireRunnableCommand(agent, input.instruction());
        Schedule schedule = validated(input.schedule(), now);
        Task task = Task.create(
            user.id(), agent.id(), title(input.title()), input.instruction(), modeOf(input), notifyOf(input));
        task.chooseModelTier(input.modelTier());
        task.changeStartText(startText);
        task.instructedBy(source, true, requestMessageIds, now);
        if (conversationId != null) {
            task.presetConversation(conversationId);
        }
        MissedPolicy missed = missedOf(input);
        schedule.applyTo(task);
        task.changeMissedPolicy(missed);
        Task saved = saved(task, evaluation);
        if (target != null) {
            aim(saved, target);
        }
        return detailOf(saved, agent);
    }


    /** 쓸 곳을 바꾸고 바로 저장한다. 암호문을 묶는 데 줄 번호가 있어야 하므로 저장한 작업만 받는다. */
    private void aim(Task task, WriteTarget target) {
        task.changeWriteTarget(target);
        SealedText sealed = contents.sealWriteTarget(task, target);
        tasks.writeBriefingItems(task.id(), sealed.content(), sealed.keyId());
    }


    /**
     * 조건 지켜보기를 만든다. 되풀이하는 시각만 받고, 켜진 되풀이 작업과 합친 하루 횟수가 상한을 넘으면 만들지 않는다(condition-watch 설계 「하루 한도」).
     *
     * @param requestMessageIds 처음 부탁이 담긴 사용자 메시지 번호. 부르는 쪽이 확인했다
     * @param evaluation 만드는 실행이 품질 평가인가. 참이면 이 지켜보기의 확인을 하루 한도에서 뺀다
     * @throws ApiException 합계가 넘으면 {@code TASK_DAILY_LIMIT_REACHED}
     */
    @Transactional
    public TaskDetail createWatch(CurrentUser user, String title, String instruction, ScheduleInput input, List<Long> requestMessageIds,
        boolean evaluation) {
        requireVisible(instruction);
        lockForNewTask(user);
        Agent agent = requirePrimary(user);
        Schedule schedule = validated(input, clock.instant());
        requireRepeating(schedule);
        requireDailyRoom(user.id(), null, schedule.cron());
        Task task = Task.watch(user.id(), agent.id(), title(title), instruction, requestMessageIds);
        schedule.applyTo(task);
        return detailOf(saved(task, evaluation), agent);
    }


    /** 새 작업을 저장하고, 품질 평가가 만들었으면 같은 트랜잭션에서 표시한다. 표시는 엔티티가 아니라 전용 쿼리로만 바꾼다. */
    private Task saved(Task task, boolean evaluation) {
        Task saved = tasks.save(task);
        if (evaluation) {
            tasks.markEvaluation(saved.id());
        }
        return saved;
    }


    /** 주인 행을 잠그고 작업 수를 센다. */
    private void lockForNewTask(CurrentUser user) {
        lockOwner(user);
        if (tasks.countByOwnerUserIdAndKindInAndStateNot(user.id(), TaskKind.USER_KINDS, TaskState.ARCHIVED) >= properties.maxPerUser()) {
            throw new ApiException(
                ErrorCode.TASK_LIMIT_REACHED, "a task limit of " + properties.maxPerUser() + " was reached");
        }
    }


    /** 하루 합계를 세기 전에 잠근다. 작업 줄보다 먼저 잠가야 동시에 온 두 요청이 함께 상한을 넘지 않는다. */
    private void lockOwner(CurrentUser user) {
        users.findByIdForUpdate(user.id())
            .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED, "sign in first"));
    }


    private static void requireRepeating(Schedule schedule) {
        if (schedule.type() != TriggerType.CRON) {
            throw new ApiException(ErrorCode.TASK_SCHEDULE_INVALID, "a condition watch must repeat");
        }
    }


    /** @param excluded 고치거나 다시 켜는 작업. 켜진 합계에서 빼고 새 시각으로 더한다. 새로 만들면 null */
    private void requireDailyRoom(Long ownerUserId, Long excluded, String cron) {
        List<String> crons = new ArrayList<>(activeCrons(ownerUserId, excluded));
        crons.add(cron);
        if (DailyRuns.busiest(crons, serviceTime.zone(), clock) > properties.maxRunsPerDay()) {
            throw new ApiException(ErrorCode.TASK_DAILY_LIMIT_REACHED, "a daily run limit of " + properties.maxRunsPerDay() + " would be exceeded");
        }
    }


    private List<String> activeCrons(Long ownerUserId, Long excluded) {
        return tasks.findByOwnerUserIdAndTypeAndStateAndKindNot(ownerUserId, TriggerType.CRON, TaskState.ACTIVE, TaskKind.BRIEFING).stream()
            .filter(task -> !task.id().equals(excluded) && !task.ended(clock.instant(), serviceTime.zone()))
            .map(Task::cronExpr)
            .toList();
    }


    /** 품질 평가가 쓸 작업을 만든다. 검사는 {@link #create(CurrentUser, TaskInput)} 와 같고, 발화한 실행을 하루 한도에서 빼도록 표시한다. */
    @Transactional
    public TaskDetail createForEvaluation(CurrentUser user, TaskInput input) {
        return create(user, input, null, null, null, List.of(), InstructionSource.ASSISTANT, true);
    }


    /**
     * 작업을 고친다. 작업 수 상한은 보지 않는다.
     *
     * <p>시각(종류, cron, {@code fireAt}, 종료일)이 저장된 값과 다를 때만 시각을 검사하고 다음 예정 시각을 다시 계산한다. 그래서
     * 이미 발화한 {@code ONCE} 작업도 같은 시각을 보내며 이름을 고칠 수 있다. 지시를 바꾸면 사용자가 정한 지시가 아닌 것으로 적는다. 화면은
     * {@link #updateOnScreen} 을 부른다.
     *
     * @param baseHash 부르는 쪽이 읽은 작업의 {@link Task#contentHash()}. 지금 값과 다르면 고치지 않고 {@code TASK_STALE} 이다
     */
    @Transactional
    public TaskDetail update(CurrentUser user, UUID taskId, TaskInput input, String baseHash) {
        return update(user, taskId, input, baseHash, List.of(), InstructionSource.ASSISTANT);
    }


    /**
     * 사용자가 작업 화면에서 저장한다. {@link #update(CurrentUser, UUID, TaskInput, String)} 와 같고 지시를 사용자가 정한 것으로 적는다.
     *
     * @param confirmInstruction 비서가 적은 지시를 사용자가 보고 맞다고 확인했는가
     */
    @Transactional
    public TaskDetail updateOnScreen(CurrentUser user, UUID taskId, TaskInput input, String baseHash, boolean confirmInstruction) {
        Instant now = clock.instant();
        return edit(user, taskId, input, baseHash, null, List.of(), InstructionSource.SCREEN, task -> {
            if (confirmInstruction) {
                requireVisible(input.instruction());
                task.instructionConfirmed(now);
            }
        });
    }


    /**
     * {@link #update(CurrentUser, UUID, TaskInput, String)} 와 같되 지켜보기에 저장한 부탁도 바꾼다. 화면에서 고친 조건은 사용자가 보낸 메시지가 아니라 저장한
     * 부탁과 어긋나므로, 부탁을 함께 주지 않으면 지켜보기의 지시문을 바꾸지 못한다(condition-watch 설계 「만들기」).
     *
     * @param requestMessageIds 새로 저장할 부탁 메시지 번호 전부. 부르는 쪽이 확인했다. 부탁을 바꾸지 않으면 빈 목록. 보통 작업이면 대화에서 적은 지시의 근거가 되는 번호다
     * @param source 지시를 저장하는 쪽
     * @throws ApiException 부탁 없이 지켜보기의 지시문을 바꾸면 {@code TASK_WATCH_INSTRUCTION_LOCKED}
     */
    @Transactional
    public TaskDetail update(CurrentUser user, UUID taskId, TaskInput input, String baseHash, List<Long> requestMessageIds,
        InstructionSource source) {
        return edit(user, taskId, input, baseHash, null, requestMessageIds, source, task -> {
        });
    }


    /**
     * {@link #update(CurrentUser, UUID, TaskInput, String)} 와 같고 할 일의 시작 글과 묻지 않고 써도 되는 곳도 바꾼다. 화면의 고치기는 둘을 받지 않아 저장된 값을
     * 그대로 둔다.
     *
     * @param startText 새 시작 글. null 이면 그대로 두고 빈 글이면 지운다
     * @param target 새로 쓸 곳. null 이면 그대로 둔다. 저장한 것과 다르면 지시를 바꾼 것과 같게 근거를 다시 적는다. 같은 곳이면 비어 있던 링크만 채운다
     * @param requestMessageIds 대화에서 적은 지시의 근거가 되는 사용자 메시지 번호. 없으면 빈 목록
     * @param source 지시를 저장하는 쪽
     */
    @Transactional
    public TaskDetail updateInConversation(CurrentUser user, UUID taskId, TaskInput input, String baseHash, String startText, WriteTarget target,
        List<Long> requestMessageIds, InstructionSource source) {
        return edit(user, taskId, input, baseHash, target, requestMessageIds, source, task -> {
            if (startText != null) {
                task.changeStartText(startText.isEmpty() ? null : startText);
            }
        });
    }


    private TaskDetail edit(CurrentUser user, UUID taskId, TaskInput input, String baseHash, WriteTarget target, List<Long> requestMessageIds,
        InstructionSource source, Consumer<Task> more) {
        Instant now = clock.instant();
        lockOwner(user);
        Task task = requireTaskForUpdate(user, taskId);
        if (!task.contentHash().equals(baseHash)) {
            throw new ApiException(ErrorCode.TASK_STALE, "the task has changed since it was read");
        }
        Agent agent = requirePrimary(user);
        boolean watch = task.kind() == TaskKind.WATCH;
        if (!watch) {
            requireRunnableCommand(agent, input.instruction());
        }
        if (watch && !requestMessageIds.isEmpty()) {
            task.changeRequest(requestMessageIds);
        } else if (watch && !input.instruction().equals(task.instruction())) {
            throw new ApiException(ErrorCode.TASK_WATCH_INSTRUCTION_LOCKED, "the instruction of a watch changes only in the conversation");
        }
        boolean instructionChanged = !input.instruction().equals(task.instruction());
        if (instructionChanged) {
            requireVisible(input.instruction());
        }
        // 지켜보기의 대화 방식, 알림, 놓친 실행은 종류가 정하므로 받은 값을 쓰지 않는다
        task.edit(agent.id(), title(input.title()), input.instruction(), watch ? task.conversationMode() : modeOf(input),
            watch ? task.notifyPolicy() : notifyOf(input));
        WriteTarget stored = task.writeTarget();
        boolean targetChanged = target != null && !target.samePlace(stored);
        if (targetChanged) {
            requireVisible(target);
        }
        task.instructedBy(source, instructionChanged || targetChanged, requestMessageIds, now);
        more.accept(task);
        // 고친 글이 평문으로 flush 되기 전에 바로 암호화한다. 같은 트랜잭션이다.
        contents.seal(task);
        if (!watch) {
            task.chooseModelTier(input.modelTier());
        }
        if (!sameSchedule(task, input.schedule())) {
            Schedule schedule = validated(input.schedule(), now, endsOnly(task, input.schedule(), now));
            if (watch) {
                requireRepeating(schedule);
                if (task.state() == TaskState.ACTIVE && schedule.next() != null) {
                    requireDailyRoom(user.id(), task.id(), schedule.cron());
                }
            }
            schedule.applyTo(task);
        }
        MissedPolicy missed = watch ? task.missedPolicy() : missedOf(input);
        if (task.missedPolicy() != missed) {
            task.changeMissedPolicy(missed);
        }
        // 빈 링크를 채우는 것은 쓸 곳을 바꾼 것이 아니라 근거와 확인은 위에서 그대로 두었다
        if (targetChanged || target != null && target.fillsLinkOf(stored)) {
            aim(task, target);
        }
        return detailOf(task, agent);
    }


    /** 멈춘다. {@code ACTIVE} 가 아니면 그대로 돌려준다. */
    @Transactional
    public TaskDetail pause(CurrentUser user, UUID taskId) {
        Task task = requireTaskForUpdate(user, taskId);
        task.pause();
        return detailOf(task);
    }


    /**
     * 사용자가 다시 켠다. {@code PAUSED} 가 아니면 그대로 돌려준다. 사람이 없는 실행은 부르지 않는다({@link TaskAgentRequests#setPaused}).
     *
     * <p>다음 예정 시각을 지금 뒤의 첫 시각으로 다시 계산한다. 멈춘 동안의 시각은 놓친 발화로 세지 않는다. 이미 지난 {@code ONCE}
     * 와 종료일이 지난 작업은 다음 예정 시각이 빈 채로 남는다.
     */
    @Transactional
    public TaskDetail resume(CurrentUser user, UUID taskId) {
        Instant now = clock.instant();
        lockOwner(user);
        Task task = requireTaskForUpdate(user, taskId);
        if (task.kind() == TaskKind.WATCH && task.state() == TaskState.PAUSED && !task.ended(now, serviceTime.zone())) {
            requireDailyRoom(user.id(), task.id(), task.cronExpr());
        }
        if (task.resume()) {
            task.moveNext(nextOf(task, now));
            if (task.kind() == TaskKind.WATCH) {
                task.markResumed(now);
            }
        }
        return detailOf(task);
    }


    /** 지운다. 줄은 {@code ARCHIVED} 로 남는다. */
    @Transactional
    public void archive(CurrentUser user, UUID taskId) {
        requireTaskForUpdate(user, taskId).archive(clock.instant());
    }


    /** 내 보관하지 않은 작업을 만든 순서의 역순으로 읽는다. */
    @Transactional(readOnly = true)
    public List<TaskDetail> list(CurrentUser user) {
        List<Task> found = tasks.findByOwnerUserIdAndKindInAndStateNotOrderByIdDesc(user.id(), TaskKind.USER_KINDS, TaskState.ARCHIVED);
        if (found.isEmpty()) {
            return List.of();
        }
        Map<Long, Agent> byAgent = agents.byIds(found.stream().map(Task::agentId).distinct().toList());
        return found.stream()
            .map(task -> detailOf(task, byAgent.get(task.agentId())))
            .toList();
    }


    /** 목록과 하루 합계다. 화면과 도구가 같은 값을 쓴다. */
    @Transactional(readOnly = true)
    public TaskOverview overview(CurrentUser user) {
        return new TaskOverview(list(user), DailyRuns.busiest(activeCrons(user.id(), null), serviceTime.zone(), clock), properties.maxRunsPerDay());
    }


    /** 내 켜진 아침 브리핑이다. 껐거나 아직 줄이 없으면 비어 있고, 없는 줄을 만들지 않는다. 만들기와 바꾸기는 {@link BriefingSchedules} 가 맡는다. */
    @Transactional(readOnly = true)
    public Optional<Task> activeBriefing(CurrentUser user) {
        return tasks.findFirstByOwnerUserIdAndKind(user.id(), TaskKind.BRIEFING).filter(task -> task.state() == TaskState.ACTIVE);
    }


    @Transactional(readOnly = true)
    public TaskDetail get(CurrentUser user, UUID taskId) {
        Task task = requireTask(user, taskId);
        return detailOf(task);
    }


    /**
     * 그 작업의 발화를 예정 시각의 역순으로 읽는다.
     *
     * @param limit 1 이상 {@link #MAX_RUNS} 이하. 범위 밖이면 {@code VALIDATION_FAILED}
     */
    @Transactional(readOnly = true)
    public List<TaskRunDetail> runs(CurrentUser user, UUID taskId, int limit) {
        if (limit < 1 || limit > MAX_RUNS) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "limit must be between 1 and " + MAX_RUNS);
        }
        Task task = requireTask(user, taskId);
        List<TaskRun> found = runs.findByTaskIdOrderByScheduledForDescIdDesc(task.id(), PageRequest.of(0, limit));
        Map<Long, UUID> publicIds = conversations.activePublicIdsOf(found.stream()
            .map(TaskRun::conversationId)
            .filter(Objects::nonNull)
            .distinct()
            .toList());
        return found.stream()
            .map(run -> new TaskRunDetail(
                run, run.conversationId() == null ? null : publicIds.get(run.conversationId())))
            .toList();
    }


    /** 그 작업의 발화가 만든 루트 실행 번호다. 보관한 작업도 든다. 평가 전용 사용자의 대화를 비울 때 그 발화가 만든 것만 고르는 데 쓴다. */
    @Transactional(readOnly = true)
    public List<Long> executionIds(CurrentUser user, UUID taskId) {
        return tasks.findByPublicIdAndOwnerUserIdAndKindIn(taskId, user.id(), TaskKind.USER_KINDS)
            .map(task -> runs.findByTaskIdOrderByScheduledForDescIdDesc(task.id(), Pageable.unpaged()).stream()
                .map(TaskRun::executionId)
                .filter(Objects::nonNull)
                .toList())
            .orElse(List.of());
    }


    private Task requireTask(CurrentUser user, UUID taskId) {
        return tasks.findByPublicIdAndOwnerUserIdAndKindIn(taskId, user.id(), TaskKind.USER_KINDS)
            .filter(task -> !task.archived())
            .orElseThrow(() -> new ApiException(ErrorCode.TASK_NOT_FOUND, NOT_FOUND_MESSAGE));
    }


    private Task requireTaskForUpdate(CurrentUser user, UUID taskId) {
        return tasks.findByPublicIdAndOwnerUserIdAndKindInForUpdate(taskId, user.id(), TaskKind.USER_KINDS)
            .filter(task -> !task.archived())
            .orElseThrow(() -> new ApiException(ErrorCode.TASK_NOT_FOUND, NOT_FOUND_MESSAGE));
    }


    private TaskDetail detailOf(Task task) {
        return detailOf(task, agents.findById(task.agentId()).orElse(null));
    }


    private TaskDetail detailOf(Task task, Agent agent) {
        Integer daily = task.type() == TriggerType.CRON ? DailyRuns.busiest(List.of(task.cronExpr()), serviceTime.zone(), clock) : null;
        return new TaskDetail(task, agent, daily, task.kind() == TaskKind.WATCH ? checkRuns.lastSeen(task).orElse(null) : null,
            task.ended(clock.instant(), serviceTime.zone()));
    }


    /** 사용자가 화면에서 보고 확인할 지시에 보이지 않는 글이 섞이지 않게 한다. */
    private static void requireVisible(String instruction) {
        if (HiddenCharacters.in(instruction)) {
            throw new ApiException(ErrorCode.TASK_INSTRUCTION_HIDDEN_CHARACTERS, "the instruction has characters that are not shown");
        }
    }


    /** 화면이 보이는 이름과 탭에도 보이지 않는 글이 섞이지 않게 한다. */
    private static void requireVisible(WriteTarget target) {
        if (target != null) {
            requireVisible(target.title());
            requireVisible(target.tab());
        }
    }


    /**
     * 지시가 {@code /이름} 스킬 커맨드면 그 이름이 작업을 돌릴 에이전트(기본 비서)의 켜진 스킬인지 저장 전에 본다.
     *
     * <p>전문 에이전트로 만든 작업은 고치면 기본 비서로 바뀐다(비서 중심 대화 스펙 DECISION23). 그 에이전트에만 있던 스킬을 부르는
     * 지시를 그대로 저장하면 다음 발화가 {@code SKILL_COMMAND_UNKNOWN} 으로 실패한다. 시각만 고쳐도 그렇게 되므로, 저장하지 않고
     * 같은 코드로 알려 지시를 고치게 한다. 스킬 목록을 읽지 못하면 그 예외가 그대로 올라간다. 이름을 확인하지 못한 지시를 저장하지
     * 않는다.
     */
    private void requireRunnableCommand(Agent agent, String instruction) {
        // 「/에이전트 이름 · 스킬」 은 발화 때 그 에이전트에게 맡기고 거기서 판정한다(비서 중심 대화 스펙 DECISION27).
        if (DelegatedSkillCommand.parse(instruction).isPresent()) {
            return;
        }
        SkillCommand.parse(instruction).ifPresent(command -> {
            if (!skillCommands.enabledNames(agent).contains(command.name())) {
                throw new ApiException(
                    ErrorCode.SKILL_COMMAND_UNKNOWN, "the primary assistant has no enabled skill named " + command.name());
            }
        });
    }


    /**
     * 작업의 에이전트다. 만들거나 내용을 고치면 늘 요청자의 기본 비서다(비서 중심 대화 스펙 REQ7, DECISION8, DECISION23).
     *
     * @throws ApiException {@code AGENT_NOT_FOUND}(기본 비서가 없다), {@code AGENT_DISABLED}(기본 비서가 꺼졌다)
     */
    private Agent requirePrimary(CurrentUser user) {
        Agent primary = primaryAgents.of(user)
            .orElseThrow(() -> new ApiException(ErrorCode.AGENT_NOT_FOUND, "no primary assistant"));
        return agents.requireStartable(user, primary.code());
    }


    /** 아직 끝나지 않은 되풀이 작업의 종료일만 바꾸는가. 오늘 회차가 돈 뒤 "오늘까지만" 이라고 하면 남은 회차가 없어도 받아 그 자리에서 끝낸다. */
    private boolean endsOnly(Task task, ScheduleInput input, Instant now) {
        return task.type() == TriggerType.CRON && input.type() == TriggerType.CRON && input.cron().strip().equals(task.cronExpr())
            && !task.ended(now, serviceTime.zone());
    }


    private Schedule validated(ScheduleInput input, Instant now) {
        return validated(input, now, false);
    }


    /**
     * 시각을 검사하고 다음 예정 시각을 계산한다.
     *
     * @param mayEnd 종료일까지 남은 회차가 없어도 받는가. 그때 다음 예정 시각은 null 이다
     */
    private Schedule validated(ScheduleInput input, Instant now, boolean mayEnd) {
        Schedule schedule = parsed(input);
        if (schedule.type() == TriggerType.ONCE) {
            Instant at = TaskSchedule.onceAt(input.fireAt(), schedule.zone(), now);
            return new Schedule(TriggerType.ONCE, null, at, null, schedule.zone(), at);
        }
        CronExpression cron = TaskSchedule.parseCron(schedule.cron());
        Instant next = TaskSchedule.nextAfter(cron, schedule.zone(), now);
        if (next == null) {
            throw new ApiException(ErrorCode.TASK_SCHEDULE_INVALID, "this cron expression never fires");
        }
        next = beforeEnd(schedule.endDate(), next, schedule.zone(), now, mayEnd);
        TaskSchedule.requireMinInterval(cron, schedule.zone(), now, properties.minInterval());
        return new Schedule(TriggerType.CRON, schedule.cron(), null, schedule.endDate(), schedule.zone(), next);
    }


    /** 종료일까지의 다음 예정 시각이다. 종료일이 지났거나 그날까지 한 번도 실행되지 않으면 저장하지 않는다. 만들자마자 끝난 작업이 말없이 남지 않게 한다. */
    private static Instant beforeEnd(LocalDate endDate, Instant next, ZoneId zone, Instant now, boolean mayEnd) {
        if (endDate == null) {
            return next;
        }
        Instant end = TaskSchedule.endOf(endDate, zone);
        if (!now.isBefore(end)) {
            throw new ApiException(ErrorCode.TASK_END_DATE_PAST, "the end date has already passed");
        }
        if (next.isBefore(end)) {
            return next;
        }
        if (mayEnd) {
            return null;
        }
        throw new ApiException(ErrorCode.TASK_END_DATE_NO_RUN, "the task never runs before the end date");
    }


    /** 요청의 시각을 저장하는 모양으로 바꾼다. 지금과 견주는 검사는 하지 않는다. */
    private Schedule parsed(ScheduleInput input) {
        if (input == null || input.type() == null) {
            throw new ApiException(ErrorCode.TASK_SCHEDULE_INVALID, "a schedule type is required");
        }
        ZoneId zone = serviceTime.zone();
        TaskSchedule.requireServiceZone(input.timeZone(), zone);
        if (input.endDate() != null && (input.type() == TriggerType.ONCE || input.endDate().isAfter(LAST_END_DATE))) {
            throw new ApiException(ErrorCode.TASK_SCHEDULE_INVALID, "an end date needs CRON and a four digit year");
        }
        if (input.type() == TriggerType.ONCE) {
            if (input.fireAt() == null) {
                throw new ApiException(ErrorCode.TASK_SCHEDULE_INVALID, "fireAt is required for ONCE");
            }
            return new Schedule(
                TriggerType.ONCE, null, input.fireAt().atZone(zone).toInstant(), null, zone, null);
        }
        if (input.cron() == null || input.cron().isBlank()) {
            throw new ApiException(ErrorCode.TASK_SCHEDULE_INVALID, "cron is required for CRON");
        }
        String cron = input.cron().strip();
        if (cron.length() > Task.CRON_MAX) {
            throw new ApiException(
                ErrorCode.TASK_SCHEDULE_INVALID,
                "a cron expression must have at most " + Task.CRON_MAX + " characters");
        }
        return new Schedule(TriggerType.CRON, cron, null, input.endDate(), zone, null);
    }


    /** 요청의 시각이 저장된 시각과 같은지 본다. 종류, cron, {@code fireAt}, 종료일을 견준다. */
    private boolean sameSchedule(Task task, ScheduleInput input) {
        Schedule requested = parsed(input);
        if (requested.type() != task.type()) {
            return false;
        }
        if (requested.type() == TriggerType.CRON) {
            return requested.cron().equals(task.cronExpr()) && Objects.equals(requested.endDate(), task.endDate());
        }
        return requested.fireAt().truncatedTo(ChronoUnit.MICROS).equals(task.fireAt());
    }


    /** 지금 뒤의 첫 예정 시각이다. 지난 {@code ONCE} 와 다음 시각이 없는 cron, 종료일이 지난 cron 은 null 이다. */
    private Instant nextOf(Task task, Instant now) {
        if (task.type() == TriggerType.ONCE) {
            return task.fireAt().isAfter(now) ? task.fireAt() : null;
        }
        return TaskSchedule.nextUntil(TaskSchedule.parseCron(task.cronExpr()), serviceTime.zone(), now, task.endDate());
    }


    private static String title(String title) {
        String stripped = title == null ? "" : title.strip();
        if (stripped.isEmpty() || stripped.length() > Task.TITLE_MAX) {
            throw new ApiException(
                ErrorCode.VALIDATION_FAILED, "a task title must have 1 to " + Task.TITLE_MAX + " characters");
        }
        return stripped;
    }


    private static ConversationMode modeOf(TaskInput input) {
        return input.conversationMode() == null ? ConversationMode.NEW_PER_RUN : input.conversationMode();
    }


    private static MissedPolicy missedOf(TaskInput input) {
        return input.missedPolicy() == null ? MissedPolicy.RUN_ONCE : input.missedPolicy();
    }


    private static NotifyPolicy notifyOf(TaskInput input) {
        return input.notifyPolicy() == null ? NotifyPolicy.ALWAYS : input.notifyPolicy();
    }


    /**
     * 검사를 지난 시각이다.
     *
     * @param next 다음 예정 시각. 지금과 견주기 전이면 null
     */
    private record Schedule(TriggerType type, String cron, Instant fireAt, LocalDate endDate, ZoneId zone, Instant next) {

        void applyTo(Task task) {
            if (type == TriggerType.CRON) {
                task.repeatUntil(cron, endDate, next);
            } else {
                task.reschedule(type, null, fireAt, next);
            }
        }
    }
}
