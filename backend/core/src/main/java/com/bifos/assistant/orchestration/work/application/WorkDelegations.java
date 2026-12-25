package com.bifos.assistant.orchestration.work.application;

import com.bifos.assistant.orchestration.delegation.application.ChildExecutionRunner;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.application.SubtaskCreation;
import com.bifos.assistant.orchestration.subtask.application.Subtasks;
import com.bifos.assistant.usage.tree.application.dto.RunOrigin;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryReads;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.orchestration.subtask.application.dto.NewSubtask;
import com.bifos.assistant.orchestration.work.application.dto.SubtaskRedo;
import com.bifos.assistant.orchestration.work.application.dto.WorkOrigin;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated.Refusal;
import com.bifos.assistant.orchestration.work.application.dto.WorkSaved;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStep;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStepOrder;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.SubtaskOrder;
import com.bifos.assistant.orchestration.subtask.domain.WorkPlan;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.orchestration.subtask.application.dto.StoppedSubtasks;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import lombok.extern.slf4j.Slf4j;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 비서가 맡긴 하위 작업 목록을 검사해 일로 저장하거나, 열린 일에 더하거나, {@code replaces} 의 하위 작업을 새 지시로 같은 자리에서 다시 하게 한다
 * (docs/features/agent/multi-task-card/design.md 의 「맡기는 도구」, spec.md 의 DECISION32).
 *
 * <p>무엇을 몇 개로 나누고 무엇이 앞인지는 비서가 정한다. 여기서는 그 목록이 저장할 수 있는 모양인지만 본다. 하나라도 어기면 아무것도 저장하지 않고
 * 고칠 방법을 담은 글로 거절한다. 다른 사용자나 다른 대화의 번호는 없는 번호와 같은 거절이다(rule-47). 한도로 거절하지 않고 저장한 뒤 차례를
 * 기다린다(스펙 DECISION23).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class WorkDelegations {

    /** 일 하나에서 그만두지 않은 하위 작업의 상한이다(스펙 DECISION29). */
    public static final int MAX_STEPS = 8;
    /** 줄 이름의 길이 상한이다. */
    public static final int NAME_MAX_CHARS = WorkStepOrder.NAME_MAX_CHARS;
    /** 지시의 길이 상한이다. 대화 메시지 상한과 같다. */
    public static final int TASK_MAX_CHARS = WorkStepOrder.TASK_MAX_CHARS;
    /** 일 하나의 하위 작업 상한을 넘었을 때의 거절 글이다. 계획 만들기도 쓴다. */
    public static final String TOO_MANY = "일 하나의 하위 작업은 " + MAX_STEPS + "개까지다. 하위 작업을 더 크게 묶어 다시 나눈다";
    private static final String PLAN_NOT_STARTED = "시작하지 않은 계획이다. preview: true 와 work_id 로 단계 목록 전체를 다시 준다";

    private final DelegatedSubtaskRepository subtasks;
    private final Subtasks store;
    private final SubtaskCreation creation;
    private final SubtaskScheduler scheduler;
    private final SubtaskTexts texts;
    private final WorkPlans workPlans;
    private final SubtaskWaits waits;
    private final ChildExecutionRunner children;
    private final ProactiveCheckGuard checkGuard;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final ResultDeliveryReads deliveries;
    private final LiveProperties<DelegationProperties> properties;
    private final UnattendedOrigins origins;


    /** 맡기기를 부른 실행의 종류다. 일은 사람의 turn 과 결과 답 자동 turn 의 루트만 만든다(설계 DECISION14). */
    public WorkOrigin kindOf(AgentExecution origin) {
        if (subtaskExecutions.findSubtaskId(origin.id()) != null) {
            return WorkOrigin.INSIDE_SUBTASK;
        }
        boolean root = origin.parentExecutionId() == null && origin.delegationKey() == null;
        if (!root || origin.unattended() || origin.conversationId() == null || checkGuard.isCheckTree(origin)) {
            return WorkOrigin.PLAIN;
        }
        return WorkOrigin.WORK;
    }


    /** {@code agent_delegate} 하나를 하위 작업 하나인 일로 만든다. 줄 이름은 {@code title}, 비었으면 지시의 첫 줄이다. {@code handovers} 는 {@link #create} 와 같다. */
    public WorkCreated createSingle(CurrentUser user, AgentExecution origin, String createKey, String agentCode, String task, String title,
        Map<String, String> handovers) {
        String name = WorkStep.nameOf(title == null || title.isBlank() ? task : title, NAME_MAX_CHARS);
        return create(user, origin, createKey, List.of(new WorkStep("1", name, agentCode, task, List.of(), List.of(), null)), null, null, handovers);
    }


    /**
     * 하위 작업 목록을 새 일로 저장하거나 {@code workId} 의 일에 더한다. {@code replaces} 가 있는 하위 작업은 사람이 고쳐 달라고 한 그 줄을 새 지시로 같은
     * 자리에서 다시 하고, 그 뒤에 이어지는 줄도 함께 다시 한다(스펙 DECISION32). 일 이름 {@code title} 은 새 일에만 적고, 더한 줄은 그 일의 이름을 잇는다.
     *
     * @param createKey 이 요청의 키. 같은 요청이 다시 오면 먼저 저장한 일을 돌려준다
     * @param handovers 에이전트 코드마다 지시 앞에 붙일 서버 안내(사용자 원문 파일). 길이 상한은 모델이 쓴 지시로만 재고, 안내는 잰 뒤에 붙인다. 다시 시도할 때도 보내도록 지시와 함께 저장한다
     */
    public WorkCreated create(
        CurrentUser user, AgentExecution origin, String createKey, List<WorkStep> written, Long workId, String title, Map<String, String> handovers) {
        try {
            WorkOrigin kind = kindOf(origin);
            if (kind != WorkOrigin.WORK) {
                throw refused(Refusal.NOT_ALLOWED, kind == WorkOrigin.INSIDE_SUBTASK
                    ? "하위 작업 안에서는 일을 나눠 맡길 수 없다. agent_delegate 로 하나씩 맡긴다"
                    : "여기서는 일을 나눠 맡길 수 없다. agent_delegate 로 하나씩 맡긴다");
            }
            var existing = subtasks.findByCreateKey(createKey + ":0");
            if (existing.isPresent()) {
                return WorkCreated.saved(existing.get().workId(), creation.savedIds(createKey, existing.get().workId()));
            }
            Long replayed = replayedEdit(user, origin, createKey, written);
            if (replayed != null) {
                return WorkCreated.saved(replayed, creation.savedIds(createKey, replayed));
            }
            WorkStepOrder checked = WorkStepOrder.of(written, true);
            if (checked.problem() != null) {
                throw refused(Refusal.INVALID_STEPS, checked.problem());
            }
            Target target = targetOf(user, origin, workId, written);
            requireReferences(target, written);
            // 열린 일에 더할 때의 개수는 저장하는 잠금 안에서 최신 줄로 본다(rule-68). 겹친 두 요청이 함께 상한을 넘지 않게 한다
            if (target.workId() == null && written.size() > MAX_STEPS) {
                throw refused(Refusal.TOO_MANY_STEPS, TOO_MANY);
            }
            Plan plan = planOf(user, written, checked.order(), handovers);
            if (target.workId() == null) {
                // 같은 결과 답에서 두 호출이 겹쳐도 앞 호출이 저장한 일을 상한에 센다. 같은 도구 호출을 재전송하면 원래 결과를 준다.
                Long created = store.locked(user.id(), now -> {
                    var saved = subtasks.findByCreateKey(createKey + ":0");
                    if (saved.isPresent()) {
                        return saved.get().workId();
                    }
                    redelegationRefusal(origin).ifPresent(refusal -> {
                        throw new StepsRefused(refusal);
                    });
                    return creation.save(user.id(), origin.conversationId(), origin.id(), null, createKey, plan.news(), title);
                });
                scheduler.schedule(user.id());
                return WorkCreated.saved(created, creation.savedIds(createKey, created));
            }
            Set<Long> resets = resetsOf(target, written);
            Set<Long> held = new LinkedHashSet<>(resets);
            plan.redoes().forEach(redo -> held.add(redo.subtaskId()));
            // 다시 줄 선 줄이 옛 넘기기와 승인을 정리하기 전에 시작하면 정리가 새 시도의 것까지 닫는다. 정리가 끝날 때까지 시작을 붙잡는다
            scheduler.holdStart(held);
            try {
                WorkSaved saved = edit(user.id(), target.workId(), origins.of(origin.id()), createKey, plan.news(), plan.redoes());
                if (saved.refusal() != null) {
                    throw refused(saved.refusal(), switch (saved.refusal()) {
                        case WORK_FINISHED -> "이 일은 이미 끝났다. work_id 없이 새 일로 맡긴다";
                        case APPROVED_RUNNING -> "고치려는 하위 작업에서 사용자가 승인한 작업이 돌고 있다. 끝난 뒤 다시 부른다";
                        case TOO_MANY_STEPS -> TOO_MANY;
                        case PLAN_NOT_STARTED -> PLAN_NOT_STARTED;
                        default -> "가리킨 하위 작업이 그만둔 줄이거나 앞뒤가 순환한다. agent_status 로 번호를 다시 읽고 고친다";
                    });
                }
                scheduler.cleanUpStopped(user.id(), saved.stopped());
                return WorkCreated.saved(saved.workId(), saved.subtaskIds());
            } finally {
                scheduler.releaseStart(held);
                scheduler.schedule(user.id());
            }
        } catch (StepsRefused ex) {
            return ex.result;
        }
    }


    /**
     * 일반 맡기기와 계획 저장은 모두 사용자 잠금 안에서 같은 호출인지 확인하고 이 검사를 거친다. 결과 답을 연 일에서 처음 맡긴 실행까지 거슬러 올라간다. 그 계통에서 첫 실패를 받은 뒤 만든 일은 아직 돌고 있어도 다시 맡기기에 센다.
     * 사람의 새 메시지는 새 실행이라 처음부터 센다. 사람이 직접 맡겨 부모 실행이 없는 일도 결과 답의 실패 시각을 기준으로 센다.
     */
    public Optional<WorkCreated> redelegationRefusal(AgentExecution origin) {
        Set<Long> origins = new HashSet<>();
        Long executionId = origin.id();
        Instant failedAt = null;
        while (executionId != null && origins.add(executionId)) {
            Instant local = subtasks.firstFailureOfOrigin(executionId);
            if (local != null && (failedAt == null || local.isBefore(failedAt))) {
                failedAt = local;
            }
            List<DelegatedSubtask> parent = deliveries.workOfAttempt(executionId)
                .map(subtasks::findByWorkIdOrderBySeqAsc).orElse(List.of());
            executionId = parent.isEmpty() ? null : parent.getFirst().originExecutionId();
            if (executionId == null && parent.stream().anyMatch(row -> row.status() == SubtaskStatus.FAILED)) {
                failedAt = parent.getFirst().workFinishedAt();
            }
        }
        if (failedAt != null && subtasks.countWorksSince(origins, failedAt) >= properties.current().maxRedelegations()) {
            return Optional.of(WorkCreated.refused(Refusal.REDELEGATION_LIMIT, "실패한 일을 다시 맡길 수 있는 횟수를 다 썼다"));
        }
        return Optional.empty();
    }


    /**
     * 고침만 있는 같은 요청이 먼저 처리됐으면 그 일 번호다. 새 줄이 없어 {@code create_key} 로 알아보지 못하므로 고친 줄의 {@code edit_key} 로 본다.
     * 검사를 다시 거치지 않아 처음과 같은 답을 준다. 요청자의 그 대화의 일이 아니면 null 이다.
     */
    private Long replayedEdit(CurrentUser user, AgentExecution origin, String createKey, List<WorkStep> steps) {
        String first = createKey + ":0";
        return steps.stream()
            .map(WorkStep::replaces)
            .filter(Objects::nonNull)
            .findFirst()
            .flatMap(subtasks::findById)
            .filter(row -> owned(user, origin, row))
            .map(row -> subtasks.findByWorkIdOrderBySeqAsc(row.workId()))
            .filter(rows -> rows.stream().anyMatch(row -> row.editKeys().contains(first)))
            .map(rows -> rows.getFirst().workId())
            .orElse(null);
    }


    /** 더할 일과 그 줄이다. 새 일이면 번호와 줄이 비어 있다. */
    private record Target(Long workId, List<DelegatedSubtask> rows) {
    }


    private Target targetOf(CurrentUser user, AgentExecution origin, Long workId, List<WorkStep> steps) {
        Long target = workId;
        List<Long> replaces = steps.stream().map(WorkStep::replaces).filter(Objects::nonNull).toList();
        if (!replaces.isEmpty()) {
            List<DelegatedSubtask> replacedRows = subtasks.findAllById(replaces);
            if (replacedRows.size() != new HashSet<>(replaces).size() || replacedRows.size() != replaces.size()
                || replacedRows.stream().anyMatch(row -> !owned(user, origin, row))) {
                throw notFound("replaces");
            }
            Set<Long> works = new HashSet<>(replacedRows.stream().map(DelegatedSubtask::workId).toList());
            if (works.size() != 1 || workId != null && !works.contains(workId)) {
                throw refused(Refusal.INVALID_STEPS, "replaces 는 모두 같은 일의 하위 작업이어야 하고 work_id 의 일과 같아야 한다. 하위 작업 하나는 한 번만 고친다");
            }
            target = works.iterator().next();
        }
        if (target == null) {
            return new Target(null, List.of());
        }
        List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(target);
        if (rows.isEmpty() || rows.stream().anyMatch(row -> !owned(user, origin, row))) {
            throw notFound("work_id");
        }
        if (rows.getFirst().workFinishedAt() != null || rows.getFirst().workStoppedAt() != null) {
            throw refused(Refusal.WORK_FINISHED, "이 일은 이미 끝났다. work_id 없이 새 일로 맡긴다");
        }
        if (rows.getFirst().status() == SubtaskStatus.PLANNED) {
            // 더하거나 다시 하는 줄은 WAITING 으로 서서 「이대로 시작」 없이 돈다(docs/features/agent/plan-preview/design.md 의 「계획을 지키는 검사」)
            throw refused(Refusal.PLAN_NOT_STARTED, PLAN_NOT_STARTED);
        }
        return new Target(target, rows);
    }


    /** {@code replaces} 와 {@code after} 의 하위 작업 번호가 이 일의 그만두지 않은 줄인지 본다. */
    private static void requireReferences(Target target, List<WorkStep> steps) {
        Map<Long, SubtaskStatus> statuses = new HashMap<>();
        target.rows().forEach(row -> statuses.put(row.id(), row.status()));
        for (WorkStep step : steps) {
            List<Long> ids = new ArrayList<>(step.afterSubtasks());
            if (step.replaces() != null) {
                ids.add(step.replaces());
            }
            for (Long id : ids) {
                if (target.workId() == null) {
                    throw refused(Refusal.INVALID_STEPS, "새 일의 after 에는 같은 요청의 key 만 넣는다. 열린 일을 고치려면 work_id 를 준다");
                }
                // 그만둔 줄인지는 저장하는 잠금 안에서 최신 줄로 본다(rule-68)
                if (!statuses.containsKey(id)) {
                    throw refused(Refusal.INVALID_STEPS, id + " 는 이 일의 하위 작업이 아니다. agent_status 로 번호를 다시 읽는다");
                }
            }
        }
    }


    /** 다시 하는 줄의 뒤에 이어져 함께 다시 하는 줄이다(스펙 REQ7). 이 요청이 직접 고치는 줄과 그만둔 줄은 뺀다. */
    private static Set<Long> resetsOf(Target target, List<WorkStep> steps) {
        Set<Long> redone = new HashSet<>();
        steps.stream().map(WorkStep::replaces).filter(Objects::nonNull).forEach(redone::add);
        Set<Long> stopped = new HashSet<>();
        target.rows().stream().filter(row -> row.status() == SubtaskStatus.STOPPED).forEach(row -> stopped.add(row.id()));
        Set<Long> resets = new LinkedHashSet<>();
        redone.forEach(id -> resets.addAll(SubtaskOrder.withDependents(target.rows(), id)));
        resets.removeAll(redone);
        resets.removeAll(stopped);
        return resets;
    }


    /** 더할 줄과 다시 할 줄이다. */
    private record Plan(List<NewSubtask> news, List<SubtaskRedo> redoes) {
    }


    private Plan planOf(CurrentUser user, List<WorkStep> steps, List<Integer> order, Map<String, String> handovers) {
        Map<String, Integer> newIndex = new HashMap<>();
        Map<String, Long> redoId = new HashMap<>();
        for (Integer index : order) {
            WorkStep step = steps.get(index);
            if (step.replaces() == null) {
                newIndex.put(step.key(), newIndex.size());
            } else {
                redoId.put(step.key(), step.replaces());
            }
        }
        Map<String, Agent> agents = new HashMap<>();
        List<NewSubtask> news = new ArrayList<>();
        List<SubtaskRedo> redoes = new ArrayList<>();
        for (Integer index : order) {
            WorkStep step = steps.get(index);
            Agent agent = agents.computeIfAbsent(step.agentCode(), code -> startable(user, code));
            List<Integer> afterNew = step.afterKeys().stream().filter(newIndex::containsKey).map(newIndex::get).toList();
            List<Long> afterExisting = new ArrayList<>(step.afterSubtasks());
            step.afterKeys().stream().filter(redoId::containsKey).map(redoId::get).forEach(afterExisting::add);
            String task = handovers.getOrDefault(step.agentCode(), "") + step.task();
            if (step.replaces() == null) {
                news.add(new NewSubtask(step.name().strip(), agent.id(), task, afterNew, afterExisting, step.purchaseScope()));
            } else {
                String summary = WorkStep.nameOf(step.task(), WorkPlan.MAX_SUMMARY);
                redoes.add(new SubtaskRedo(step.replaces(), step.name().strip(), agent.id(), task, summary, afterNew, afterExisting));
            }
        }
        return new Plan(news, redoes);
    }


    private Agent startable(CurrentUser user, String agentCode) {
        try {
            return children.startableAgent(user, agentCode);
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.AGENT_DISABLED) {
                throw refused(Refusal.AGENT_DISABLED, "꺼진 에이전트다: " + agentCode + ". 다른 에이전트에 맡기거나 직접 처리한다");
            }
            if (ex.code() == ErrorCode.AGENT_NOT_FOUND) {
                throw refused(Refusal.AGENT_UNAVAILABLE, "맡길 수 없는 에이전트다: " + agentCode + ". agent_list 로 code 를 다시 확인한다");
            }
            throw ex;
        }
    }


    private static boolean owned(CurrentUser user, AgentExecution origin, DelegatedSubtask row) {
        return Objects.equals(row.userId(), user.id()) && Objects.equals(row.conversationId(), origin.conversationId());
    }


    /**
     * 열린 일에 하위 작업을 더하고, 사람이 고쳐 달라고 한 하위 작업을 새 지시로 같은 자리에서 다시 하게 한다(스펙 DECISION32). 사용자 잠금 안의 트랜잭션
     * 하나라 그 사이 일이 마무리되어 결과 답이 먼저 열리지 않는다. 다시 하는 줄과 그 뒤에 이어지는 줄은 끝났어도 처음 시작처럼 다시 줄 선다. 도는 실행을
     * 멈추고 남은 넘기기와 승인을 정리하는 일은 부르는 쪽이 잠금 밖에서 한다.
     *
     * @param editor 고친 실행의 출처. 참인 값을 더한 줄과 다시 하는 줄에 적는다
     * @return {@code stopped} 는 정리할 줄(다시 하는 줄과 함께 다시 하는 줄)과 그 가운데 도는 실행이다. 마무리했거나 그만둔 일이면
     * {@code WORK_FINISHED}, 정리할 줄에서 승인한 실행이 돌면 {@code APPROVED_RUNNING} 이고 아무것도 바꾸지 않는다
     */
    private WorkSaved edit(Long userId, Long workId, RunOrigin editor, String createKey, List<NewSubtask> steps, List<SubtaskRedo> redoes) {
        if (!steps.isEmpty()) {
            WorkStepOrder.requireOrdered(steps);
        }
        try {
            return store.locked(userId, now -> {
                List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
                // 고침만 있는 요청은 새 줄이 없어 고친 줄에 남긴 키로 같은 요청을 알아본다
                if (subtasks.findByCreateKey(createKey + ":0").isPresent()
                    || rows.stream().anyMatch(row -> row.editKeys().contains(createKey + ":0"))) {
                    return new WorkSaved(workId, creation.savedIds(createKey, workId), WorkSaved.NONE, null);
                }
                if (rows.isEmpty() || rows.getFirst().workFinishedAt() != null || rows.getFirst().workStoppedAt() != null) {
                    return WorkSaved.refused(Refusal.WORK_FINISHED);
                }
                if (rows.getFirst().status() == SubtaskStatus.PLANNED) {
                    return WorkSaved.refused(Refusal.PLAN_NOT_STARTED);
                }
                Map<Long, DelegatedSubtask> byId = rows.stream().collect(Collectors.toMap(DelegatedSubtask::id, Function.identity()));
                // 잠금 밖에서 본 줄은 그사이 다른 고침이 바꿨을 수 있다. 그만둔 줄과 순환을 최신 줄로 다시 본다(rule-68)
                if (referencesStopped(byId, steps, redoes) || SubtaskOrder.hasCycle(edgesAfter(rows, steps, redoes))) {
                    return WorkSaved.refused(Refusal.INVALID_STEPS);
                }
                if (rows.stream().filter(row -> row.status() != SubtaskStatus.STOPPED).count() + steps.size() > MAX_STEPS) {
                    return WorkSaved.refused(Refusal.TOO_MANY_STEPS);
                }
                Set<Long> touched = new LinkedHashSet<>();
                redoes.forEach(redo -> touched.add(redo.subtaskId()));
                redoes.forEach(redo -> touched.addAll(SubtaskOrder.withDependents(rows, redo.subtaskId())));
                touched.removeIf(id -> !byId.containsKey(id) || byId.get(id).status() == SubtaskStatus.STOPPED);
                if (!touched.isEmpty() && waits.lockForStop(userId, touched)) {
                    return WorkSaved.refused(Refusal.APPROVED_RUNNING);
                }
                List<Long> running = touched.stream()
                    .map(byId::get)
                    .filter(row -> row.status() == SubtaskStatus.RUNNING && row.currentExecutionId() != null)
                    .map(DelegatedSubtask::currentExecutionId)
                    .toList();
                DelegatedSubtask first = rows.getFirst();
                List<Long> added = steps.isEmpty() ? List.of()
                    : creation.insertRows(workId, rows.getLast().seq() + 1, userId, first.conversationId(), first.originExecutionId(),
                        first.questionMessageId(), createKey, steps, texts.title(first), now, null).stream().map(DelegatedSubtask::id).toList();
                touched.forEach(id -> subtasks.requeueAsNew(id, now));
                Set<Long> edited = new LinkedHashSet<>(added);
                edited.addAll(touched);
                if (editor.fromUnattendedWork()) {
                    subtasks.markUnattendedEdit(edited);
                }
                if (editor.viewOnly()) {
                    subtasks.markViewOnlyEdit(edited);
                }
                for (SubtaskRedo redo : redoes) {
                    if (!Objects.equals(byId.get(redo.subtaskId()).agentId(), redo.agentId())) {
                        subtasks.changeAgent(redo.subtaskId(), redo.agentId(), RunSession.newSessionId());
                    }
                }
                Map<Integer, String> summaries = new HashMap<>();
                for (int index = 0; index < redoes.size(); index++) {
                    SubtaskRedo redo = redoes.get(index);
                    DelegatedSubtask row = subtasks.findById(redo.subtaskId()).orElseThrow();
                    List<Long> dependsOn = new ArrayList<>(redo.afterExisting());
                    redo.afterNew().forEach(at -> dependsOn.add(added.get(at)));
                    // 고친 줄의 순번은 이 요청이 더한 새 줄 뒤에 잇는다. 같은 요청이 다시 오면 처음과 같은 번호 목록을 돌려준다
                    row.rewrite(redo.name(), redo.task(), texts.title(row), texts.plan(row).orElse(null), dependsOn, createKey + ":" + (added.size() + index));
                    texts.seal(row);
                    if (row.plannedAt() != null) {
                        summaries.put(row.seq(), redo.summary());
                    }
                }
                workPlans.replaceStepSummaries(workId, summaries);
                subtasks.flush();
                store.settleWorkLocked(workId, now);
                List<Long> saved = new ArrayList<>(added);
                redoes.forEach(redo -> saved.add(redo.subtaskId()));
                return new WorkSaved(workId, saved, new StoppedSubtasks(List.copyOf(touched), running, false), null);
            });
        } catch (DataIntegrityViolationException ex) {
            log.info("같은 요청의 하위 작업이 먼저 더해졌다 userId={}", userId);
            return subtasks.findByCreateKey(createKey + ":0")
                .map(row -> new WorkSaved(row.workId(), creation.savedIds(createKey, row.workId()), WorkSaved.NONE, null))
                .orElseThrow(() -> ex);
        }
    }


    /** 이 요청이 고치거나 앞 작업으로 가리킨 기존 줄 가운데 없어졌거나 그만둔 줄이 있는가. */
    private static boolean referencesStopped(Map<Long, DelegatedSubtask> byId, List<NewSubtask> steps, List<SubtaskRedo> redoes) {
        List<Long> ids = new ArrayList<>();
        steps.forEach(step -> ids.addAll(step.afterExisting()));
        redoes.forEach(redo -> {
            ids.add(redo.subtaskId());
            ids.addAll(redo.afterExisting());
        });
        return ids.stream().anyMatch(id -> !byId.containsKey(id) || byId.get(id).status() == SubtaskStatus.STOPPED);
    }


    /** 이 요청을 저장한 뒤의 앞뒤 관계다. 그만둔 줄은 빼고, 고친 줄은 새 관계로, 새 줄은 {@code new:<순번>} 으로 둔다. */
    private static Map<String, List<String>> edgesAfter(List<DelegatedSubtask> rows, List<NewSubtask> steps, List<SubtaskRedo> redoes) {
        Map<String, List<String>> edges = new HashMap<>();
        Set<Long> redone = new HashSet<>();
        redoes.forEach(redo -> redone.add(redo.subtaskId()));
        rows.stream()
            .filter(row -> row.status() != SubtaskStatus.STOPPED && !redone.contains(row.id()))
            .forEach(row -> edges.put("#" + row.id(), row.dependsOn().stream().map(id -> "#" + id).toList()));
        for (int index = 0; index < steps.size(); index++) {
            edges.put("new:" + index, targets(steps.get(index).after(), steps.get(index).afterExisting()));
        }
        redoes.forEach(redo -> edges.put("#" + redo.subtaskId(), targets(redo.afterNew(), redo.afterExisting())));
        return edges;
    }


    private static List<String> targets(List<Integer> afterNew, List<Long> afterExisting) {
        List<String> to = new ArrayList<>();
        afterNew.forEach(index -> to.add("new:" + index));
        afterExisting.forEach(id -> to.add("#" + id));
        return to;
    }


    private static StepsRefused notFound(String field) {
        return refused(Refusal.NOT_FOUND, field + " 의 번호를 찾을 수 없다. agent_status 를 인자 없이 불러 이 대화의 일과 하위 작업 번호를 다시 읽는다");
    }


    private static StepsRefused refused(Refusal refusal, String detail) {
        return new StepsRefused(WorkCreated.refused(refusal, detail));
    }


    /** 검사를 어긴 자리에서 바로 거절을 돌려주려고 쓴다. 밖으로 나가지 않는다. */
    private static final class StepsRefused extends RuntimeException {

        private final transient WorkCreated result;


        private StepsRefused(WorkCreated result) {
            super(result.detail(), null, false, false);
            this.result = result;
        }
    }
}
