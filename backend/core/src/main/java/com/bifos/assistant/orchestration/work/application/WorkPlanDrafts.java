package com.bifos.assistant.orchestration.work.application;

import com.bifos.assistant.chat.modelchoice.application.DelegatedModelTiers;
import com.bifos.assistant.chat.modelchoice.application.dto.PickedTier;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.attachment.application.SentTextAttachments;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.orchestration.delegation.application.ChildExecutionRunner;
import com.bifos.assistant.orchestration.subtask.application.SubtaskCreation;
import com.bifos.assistant.orchestration.subtask.application.Subtasks;
import com.bifos.assistant.orchestration.subtask.application.dto.NewSubtask;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated.Refusal;
import com.bifos.assistant.orchestration.work.application.dto.WorkOrigin;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStep;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStepOrder;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.WorkPlan;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import com.bifos.assistant.orchestration.work.application.dto.PlanDraft;
import com.bifos.assistant.orchestration.work.application.dto.PlanStep;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * 비서가 {@code agent_delegate_steps} 의 {@code preview} 로 넘긴 계획을 시작하지 않는 일로 저장하거나, 같은 일 번호의 계획을 통째로 고친다
 * (docs/features/agent/plan-preview/design.md 의 「계획 만들기」, 「계획 고치기」).
 *
 * <p>단계는 하위 작업 줄이 되고 줄 상태는 {@code PLANNED} 다. 저장한 뒤 조건이 맞으면 시작 서비스가 차례 정하기를 부른다. 이 서비스는 계획의 저장과 고치기를 맡는다. 검사는 맡기기와 같은 {@link WorkStepOrder} 에 질문과 단계 설명의 상한({@link WorkPlan#problems})을 더한다. 하나라도 어기면
 * 아무것도 저장하지 않고 고칠 방법을 담은 글로 거절한다. 단계의 순서는 {@code after} 를 따른 순서이고 그 i 번째 단계가 순번 i 줄이다. 그래서 앞 단계는 늘
 * 작은 순번이라 고칠 때 남는 줄이 지울 줄을 가리키지 않는다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class WorkPlanDrafts {

    private final WorkDelegations works;
    private final RedelegationLimit redelegations;
    private final Subtasks store;
    private final SubtaskCreation creation;
    private final DelegatedSubtaskRepository subtasks;
    private final SubtaskTexts texts;
    private final ChildExecutionRunner children;
    private final AgentService agents;
    private final WorkPlans plans;
    private final SentTextAttachments sentTexts;
    private final UnattendedOrigins origins;
    private final DelegatedModelTiers delegatedTiers;


    /**
     * 계획을 새 일로 저장하거나 {@code draft.workId()} 의 계획을 고친다. 같은 {@code createKey} 의 요청이 다시 오면 처음 결과를 돌려준다.
     *
     * @return 저장한 일 번호와 순번 순의 하위 작업 번호. 거절이면 까닭과 고칠 방법
     */
    public WorkCreated save(CurrentUser user, AgentExecution origin, String createKey, PlanDraft draft) {
        WorkOrigin kind = works.kindOf(origin);
        if (kind != WorkOrigin.WORK) {
            return WorkCreated.refused(Refusal.NOT_ALLOWED, kind == WorkOrigin.INSIDE_SUBTASK
                ? "하위 작업 안에서는 계획 없이 맡은 일을 한다. 나눠 맡길 것이 있으면 agent_delegate 로 하나씩 맡긴다"
                : "여기서는 계획 카드를 보일 수 없다. agent_delegate 로 하나씩 맡긴다");
        }
        Optional<DelegatedSubtask> existing = subtasks.findByCreateKey(createKey + ":0");
        if (existing.isPresent()) {
            return WorkCreated.saved(existing.get().workId(), idsBySeq(existing.get().workId()));
        }
        List<PlanStep> written = draft.steps();
        WorkStepOrder checked = WorkStepOrder.of(written.stream().map(WorkPlanDrafts::asStep).toList(), false);
        if (checked.problem() != null) {
            return WorkCreated.refused(Refusal.INVALID_STEPS, checked.problem());
        }
        if (written.size() > WorkDelegations.MAX_STEPS) {
            return WorkCreated.refused(Refusal.TOO_MANY_STEPS, WorkDelegations.TOO_MANY);
        }
        List<PlanStep> ordered = checked.order().stream().map(written::get).toList();
        WorkPlan plan = WorkPlan.of(draft.questions(), draft.known(),
            ordered.stream().map(step -> new WorkPlan.Step(step.summary() == null ? null : step.summary().strip())).toList());
        List<String> problems = plan.problems(ordered.size());
        if (!problems.isEmpty()) {
            return WorkCreated.refused(Refusal.INVALID_STEPS, "계획의 칸을 고쳐 다시 부른다: " + String.join(", ", problems));
        }
        List<NewSubtask> news;
        try {
            news = subtasksOf(user, origin, ordered);
            // 고치는 계획은 이 turn 이 아니라 그 계획을 만든 실행의 범주로 돈다
            Long from = draft.workId() == null ? origin.id() : planOrigin(user, origin, draft.workId()).orElse(origin.id());
            for (int index = 0; index < news.size(); index++) {
                Agent agent = agents.requireById(news.get(index).agentId());
                PickedTier picked = delegatedTiers.pick(user, origin.conversationId(), from, agent, ordered.get(index).modelTier());
                if (!picked.accepted()) {
                    return WorkCreated.refused(Refusal.MODEL_TIER_UNAVAILABLE, picked.problem());
                }
                news.set(index, news.get(index).onTier(picked.tier()));
            }
        } catch (ApiException ex) {
            return refusedAgent(ex);
        }
        if (ordered.stream().anyMatch(step -> step.purchaseScope() == PurchaseScope.PREPARE || step.purchaseScope() == PurchaseScope.BUY)) {
            plan = plan.withPurchasePreparation();
        }
        WorkPlan requested = draft.withUserMessage() ? plan.withOriginalMessage() : plan;
        return draft.workId() == null
            ? create(user, origin, createKey, news, draft.title(), requested)
            : edit(user, origin, createKey, draft.workId(), news, draft.title(), requested);
    }


    private WorkCreated create(CurrentUser user, AgentExecution origin, String createKey, List<NewSubtask> news, String title, WorkPlan plan) {
        WorkStepOrder.requireOrdered(news);
        try {
            return store.locked(user.id(), now -> {
                Optional<DelegatedSubtask> existing = subtasks.findByCreateKey(createKey + ":0");
                if (existing.isPresent()) {
                    Long workId = existing.get().workId();
                    return WorkCreated.saved(workId, idsBySeq(workId));
                }
                Optional<WorkCreated> refusal = redelegations.refusalOf(origin)
                    .or(() -> originalProblem(user, origin.conversationId(), origin.id(), news, plan));
                if (refusal.isPresent()) {
                    return refusal.get();
                }
                var rows = creation.insertRows(null, 0, user.id(), origin.conversationId(), origin.id(), null, createKey, news, title, now, plans.write(plan));
                return WorkCreated.saved(rows.getFirst().id(), rows.stream().map(DelegatedSubtask::id).toList());
            });
        } catch (DataIntegrityViolationException ex) {
            log.info("같은 요청의 계획이 먼저 저장됐다 userId={}", user.id());
            return subtasks.findByCreateKey(createKey + ":0")
                .map(row -> WorkCreated.saved(row.workId(), idsBySeq(row.workId())))
                .orElseThrow(() -> ex);
        }
    }


    /**
     * 열린 계획의 단계 목록을 통째로 바꾼다(설계 DECISION11). 순번으로 맞춰 남는 줄은 고치고, 모자라면 더하고, 넘치면 지운다. 첫 줄은 지우지 않아 일 번호가
     * 그대로다. 일괄 update 를 먼저 하고 남는 줄을 다시 읽어 고친 뒤 한 번만 감싼다. 조건부 update 가 영속성 문맥을 비우기 때문이다.
     */
    private WorkCreated edit(
        CurrentUser user, AgentExecution origin, String createKey, Long workId, List<NewSubtask> news, String title, WorkPlan plan) {
        String editKey = createKey + ":0";
        return store.locked(user.id(), now -> {
            List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
            if (rows.isEmpty() || rows.stream().anyMatch(row -> !Objects.equals(row.userId(), user.id())
                || !Objects.equals(row.conversationId(), origin.conversationId()))) {
                return WorkCreated.refused(Refusal.NOT_FOUND,
                    "work_id 의 번호를 찾을 수 없다. agent_status 를 인자 없이 불러 이 대화의 일과 하위 작업 번호를 다시 읽는다");
            }
            if (rows.getFirst().editKeys().contains(editKey)) {
                return WorkCreated.saved(workId, rows.stream().map(DelegatedSubtask::id).toList());
            }
            Optional<String> closed = plans.closedReason(user, rows, now);
            if (closed.isPresent()) {
                return WorkCreated.refused(Refusal.PLAN_CLOSED, closed.get());
            }
            if (!keepsPurchases(rows, news)) {
                return WorkCreated.refused(Refusal.PURCHASE_NOT_REPLACEABLE, "이 계획을 고쳐서는 구매를 새로 맡길 수 없다. 이번에는 아무것도 바꾸지 않았다");
            }
            boolean keepOriginal = plans.read(rows.getFirst()).map(WorkPlan::withUserMessage).orElse(false);
            WorkPlan updated = keepOriginal ? plan.withOriginalMessage() : plan;
            Optional<WorkCreated> refusal = originalProblem(user, origin.conversationId(), rows.getFirst().originExecutionId(), news, updated);
            if (refusal.isPresent()) {
                return refusal.get();
            }
            String json = plans.write(updated);
            String workTitle = title != null ? title : texts.title(rows.getFirst());
            int keep = Math.min(rows.size(), news.size());
            List<Long> excess = rows.subList(keep, rows.size()).stream().map(DelegatedSubtask::id).toList();
            if (!excess.isEmpty()) {
                subtasks.deletePlanned(excess);
            }
            List<Long> ids = new ArrayList<>(rows.subList(0, keep).stream().map(DelegatedSubtask::id).toList());
            for (int seq = 0; seq < keep; seq++) {
                if (!Objects.equals(rows.get(seq).agentId(), news.get(seq).agentId())) {
                    subtasks.changeAgent(ids.get(seq), news.get(seq).agentId(), RunSession.newSessionId());
                }
            }
            subtasks.replan(workId, now);
            if (news.size() > keep) {
                ids.addAll(insertExtra(user, rows.getFirst(), createKey, news, keep, ids, workTitle, now, json));
            }
            if (origins.fromUnattendedWork(origin.id())) {
                // 단계 목록을 통째로 바꾸므로 남는 줄도 고친 실행의 지시다
                subtasks.markUnattendedEdit(ids);
            }
            if (origins.viewOnly(origin.id())) {
                subtasks.markViewOnlyEdit(ids);
            }
            for (int seq = 0; seq < keep; seq++) {
                DelegatedSubtask row = subtasks.findById(ids.get(seq)).orElseThrow();
                row.narrowPurchase(Objects.equals(rows.get(seq).agentId(), news.get(seq).agentId()) ? news.get(seq).purchaseScope() : null);
                row.onTier(news.get(seq).modelTier());
                row.rewrite(news.get(seq).name(), news.get(seq).task(), workTitle, json, news.get(seq).after().stream().map(ids::get).toList(),
                    createKey + ":" + seq);
                texts.seal(row);
            }
            subtasks.flush();
            return WorkCreated.saved(workId, ids);
        });
    }


    /** 고친 계획의 단계가 적은 구매 범위를 순번이 같은 줄이 모두 이어받는가. 구매는 새 계획에만 등록한다. */
    private static boolean keepsPurchases(List<DelegatedSubtask> rows, List<NewSubtask> news) {
        for (int seq = 0; seq < news.size(); seq++) {
            NewSubtask step = news.get(seq);
            if (step.purchaseScope() == null) {
                continue;
            }
            if (seq >= rows.size() || !Objects.equals(rows.get(seq).agentId(), step.agentId()) || rows.get(seq).purchaseScope() == null
                || rows.get(seq).purchaseScope().narrow(step.purchaseScope()) != step.purchaseScope()) {
                return false;
            }
        }
        return true;
    }


    /** 고친 계획에서 모자란 줄을 남는 줄 뒤 순번으로 더한다. 남는 줄을 가리키는 앞 단계는 기존 번호로 넘긴다. */
    private List<Long> insertExtra(CurrentUser user, DelegatedSubtask first, String createKey, List<NewSubtask> news, int keep, List<Long> kept,
        String workTitle, Instant now, String json) {
        List<NewSubtask> extra = new ArrayList<>();
        for (NewSubtask step : news.subList(keep, news.size())) {
            List<Integer> after = step.after().stream().filter(index -> index >= keep).map(index -> index - keep).toList();
            List<Long> afterExisting = step.after().stream().filter(index -> index < keep).map(kept::get).toList();
            extra.add(new NewSubtask(step.name(), step.agentId(), step.task(), after, afterExisting).onTier(step.modelTier()));
        }
        int firstSeq = subtasks.findById(kept.getLast()).map(DelegatedSubtask::seq).orElse(keep - 1) + 1;
        return creation.insertRows(first.workId(), firstSeq, user.id(), first.conversationId(), first.originExecutionId(), first.questionMessageId(),
            createKey, extra, workTitle, now, json).stream().map(DelegatedSubtask::id).toList();
    }


    /** 순번 순의 단계를 저장할 줄로 바꾼다. 에이전트가 빈 단계는 계획을 만든 turn 의 에이전트가 맡는다(설계 「비서가 직접 하던 일」). */
    private List<NewSubtask> subtasksOf(CurrentUser user, AgentExecution origin, List<PlanStep> ordered) {
        Map<String, Integer> position = new HashMap<>();
        for (int index = 0; index < ordered.size(); index++) {
            position.put(ordered.get(index).key(), index);
        }
        Map<String, Agent> resolved = new HashMap<>();
        List<NewSubtask> news = new ArrayList<>();
        for (PlanStep step : ordered) {
            String code = WorkStepOrder.blank(step.agentCode()) ? agents.requireById(origin.agentId()).code() : step.agentCode();
            Agent agent = resolved.computeIfAbsent(code, it -> children.startableAgent(user, it));
            news.add(new NewSubtask(step.name().strip(), agent.id(), step.task(), step.afterKeys().stream().map(position::get).toList(), List.of(),
                step.purchaseScope(), null));
        }
        return news;
    }


    /** 고칠 계획을 만든 실행이다. 요청자의 그 대화의 일이 아니면 비었고, 그 거절은 잠금 안에서 한다. */
    private Optional<Long> planOrigin(CurrentUser user, AgentExecution origin, Long workId) {
        return subtasks.findByWorkIdOrderBySeqAsc(workId).stream().findFirst()
            .filter(row -> Objects.equals(row.userId(), user.id()) && Objects.equals(row.conversationId(), origin.conversationId()))
            .map(DelegatedSubtask::categoryExecutionId);
    }


    private Optional<WorkCreated> originalProblem(CurrentUser user, Long conversationId, Long originId, List<NewSubtask> steps, WorkPlan plan) {
        if (!plan.withUserMessage()) {
            return Optional.empty();
        }
        List<Agent> targets = steps.stream().map(NewSubtask::agentId).distinct().map(agents::requireById).toList();
        return sentTexts.planProblem(user.id(), conversationId, originId, targets)
            .map(problem -> WorkCreated.refused(Refusal.ORIGINAL_UNAVAILABLE, problem.message() + " " + problem.next() + "."));
    }


    private List<Long> idsBySeq(Long workId) {
        return subtasks.findByWorkIdOrderBySeqAsc(workId).stream().map(DelegatedSubtask::id).toList();
    }


    private static WorkStep asStep(PlanStep step) {
        return new WorkStep(step.key(), step.name(), step.agentCode(), step.task(), step.afterKeys(), List.of(), null);
    }


    private static WorkCreated refusedAgent(ApiException ex) {
        if (ex.code() == ErrorCode.AGENT_DISABLED) {
            return WorkCreated.refused(Refusal.AGENT_DISABLED, "꺼진 에이전트다. 다른 에이전트에 맡기거나 agent_code 를 비워 직접 한다");
        }
        if (ex.code() == ErrorCode.AGENT_NOT_FOUND) {
            return WorkCreated.refused(Refusal.AGENT_UNAVAILABLE, "맡길 수 없는 에이전트다. agent_list 로 code 를 다시 확인한다");
        }
        throw ex;
    }
}
