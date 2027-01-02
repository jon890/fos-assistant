package com.bifos.assistant.orchestration.work.application;

import com.bifos.assistant.orchestration.delegation.domain.DelegationGuidance;
import com.bifos.assistant.chat.modelchoice.application.DelegatedModelTiers;
import com.bifos.assistant.chat.modelchoice.application.dto.PickedTier;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.orchestration.delegation.application.ChildExecutionRunner;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.application.SubtaskCreation;
import com.bifos.assistant.orchestration.subtask.application.Subtasks;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import com.bifos.assistant.agent.domain.Agent;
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
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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
    private final WorkEdits edits;
    private final RedelegationLimit redelegations;
    private final ChildExecutionRunner children;
    private final ProactiveCheckGuard checkGuard;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final UnattendedOrigins origins;
    private final DelegatedModelTiers delegatedTiers;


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


    /** {@code agent_delegate} 하나를 하위 작업 하나인 일로 만든다. 줄 이름은 {@code title}, 비었으면 지시의 첫 줄이다. {@code modelTier} 와 {@code handovers} 는 {@link #create} 와 같다. */
    public WorkCreated createSingle(CurrentUser user, AgentExecution origin, String createKey, String agentCode, String task, String title,
        String modelTier, Map<String, String> handovers) {
        return createSingle(user, origin, createKey, agentCode, task, title, modelTier, handovers, null);
    }


    /** 별도 안내와 원래 지시를 섞지 않고 하위 작업 하나인 일을 만든다. */
    public WorkCreated createSingle(CurrentUser user, AgentExecution origin, String createKey, String agentCode, String task, String title,
        String modelTier, Map<String, String> handovers, DelegationGuidance guidance) {
        String name = WorkStep.nameOf(title == null || title.isBlank() ? task : title, NAME_MAX_CHARS);
        WorkStep step = new WorkStep("1", name, agentCode, task, List.of(), List.of(), null, null, List.of(), modelTier);
        return create(user, origin, createKey, List.of(step), null, null, handovers, guidance);
    }


    /**
     * 하위 작업 목록을 새 일로 저장하거나 {@code workId} 의 일에 더한다. {@code replaces} 가 있는 하위 작업은 사람이 고쳐 달라고 한 그 줄을 새 지시로 같은
     * 자리에서 다시 하고, 그 뒤에 이어지는 줄도 함께 다시 한다(스펙 DECISION32). 일 이름 {@code title} 은 새 일에만 적고, 더한 줄은 그 일의 이름을 잇는다.
     *
     * @param createKey 이 요청의 키. 같은 요청이 다시 오면 먼저 저장한 일을 돌려준다
     * @param handovers 에이전트 코드마다 지시 앞에 붙일 서버 안내(사용자 원문 파일). 길이 상한은 task 로 재고, 안내는 잰 뒤에 붙인다. 다시 시도할 때도 보내도록 지시와 함께 저장한다
     */
    public WorkCreated create(
        CurrentUser user, AgentExecution origin, String createKey, List<WorkStep> written, Long workId, String title, Map<String, String> handovers) {
        return create(user, origin, createKey, written, workId, title, handovers, null);
    }


    private WorkCreated create(CurrentUser user, AgentExecution origin, String createKey, List<WorkStep> written, Long workId, String title,
        Map<String, String> handovers, DelegationGuidance guidance) {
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
            Plan plan = planOf(user, origin, target, written, checked.order(), handovers, guidance);
            if (target.workId() == null) {
                // 같은 결과 답에서 두 호출이 겹쳐도 앞 호출이 저장한 일을 상한에 센다. 같은 도구 호출을 재전송하면 원래 결과를 준다.
                Long created = store.locked(user.id(), now -> {
                    var saved = subtasks.findByCreateKey(createKey + ":0");
                    if (saved.isPresent()) {
                        return saved.get().workId();
                    }
                    redelegations.refusalOf(origin).ifPresent(refusal -> {
                        throw new StepsRefused(refusal);
                    });
                    return creation.save(user.id(), origin.conversationId(), origin.id(), null, createKey, plan.news(), title, null);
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
                WorkSaved saved = edits.edit(user.id(), target.workId(), origins.of(origin.id()), createKey, plan.news(), plan.redoes());
                if (saved.refusal() != null) {
                    throw refused(saved.refusal(), switch (saved.refusal()) {
                        case WORK_FINISHED -> "이 일은 이미 끝났다. work_id 없이 새 일로 맡긴다";
                        case APPROVED_RUNNING -> "고치려는 하위 작업에서 사용자가 승인한 작업이 돌고 있거나 보낸 결제의 결과를 확인하고 있다. 끝난 뒤 다시 부른다";
                        case PURCHASE_NOT_REPLACEABLE -> "구매는 열린 일에서 바꾸거나 더할 수 없다. 이번에는 아무것도 바꾸지 않았다";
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


    private Plan planOf(CurrentUser user, AgentExecution origin, Target target, List<WorkStep> steps, List<Integer> order, Map<String, String> handovers, DelegationGuidance guidance) {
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
                news.add(new NewSubtask(step.name().strip(), agent.id(), task, afterNew, afterExisting, step.purchaseScope(),
                    pickedTier(user, origin, target, agent, step.modelTier()), guidance));
            } else {
                String summary = WorkStep.nameOf(step.task(), WorkPlan.MAX_SUMMARY);
                ModelTier tier = WorkStepOrder.blank(step.modelTier()) ? usableStoredTier(user, origin, target, agent, step.replaces())
                    : pickedTier(user, origin, target, agent, step.modelTier());
                redoes.add(new SubtaskRedo(step.replaces(), step.name().strip(), agent.id(), task, summary, afterNew, afterExisting,
                    step.purchaseScope(), tier));
            }
        }
        return new Plan(news, redoes);
    }


    /** 비서가 고른 단계를 확인한다. 열린 일에 더하거나 고치는 줄은 이 turn 이 아니라 그 일을 맡긴 실행의 범주로 돈다. */
    private ModelTier pickedTier(CurrentUser user, AgentExecution origin, Target target, Agent agent, String name) {
        PickedTier picked = pick(user, origin, target, agent, name);
        if (!picked.accepted()) {
            throw refused(Refusal.MODEL_TIER_UNAVAILABLE, picked.problem());
        }
        return picked.tier();
    }


    /**
     * 칸을 비우고 다시 하는 줄이 쓸 단계다. 줄에 적힌 단계를 그대로 쓴다. 그 단계가 맡긴 뒤에 비었거나 바꾼 에이전트에게 없으면 null 이고 비서와 같은 단계로 돈다. 거절하면
     * 실패 안내대로 칸을 비운 비서가 같은 거절을 되풀이해 받는다.
     */
    private ModelTier usableStoredTier(CurrentUser user, AgentExecution origin, Target target, Agent agent, Long subtaskId) {
        return target.rows().stream().filter(row -> row.id().equals(subtaskId)).findFirst()
            .map(DelegatedSubtask::modelTier)
            .map(stored -> pick(user, origin, target, agent, stored.name()).tier())
            .orElse(null);
    }


    private PickedTier pick(CurrentUser user, AgentExecution origin, Target target, Agent agent, String name) {
        Long from = target.workId() == null ? origin.id() : DelegatedSubtask.categoryExecutionIdOf(target.rows());
        return delegatedTiers.pick(user, origin.conversationId(), from, agent, name);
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
