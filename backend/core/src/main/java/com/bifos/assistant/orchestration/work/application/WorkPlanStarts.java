package com.bifos.assistant.orchestration.work.application;

import com.bifos.assistant.chat.modelchoice.application.dto.AcceptedQuota;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelchoice.application.SharedQuotaGate;
import com.bifos.assistant.chat.modelchoice.application.service.FollowedModelTiers;
import com.bifos.assistant.chat.conversation.application.dto.AcceptedAccount;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.application.Subtasks;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.WorkPlan;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 계획 줄의 시작 전이를 사용자 잠금 안에서 일관되게 처리한다. */
@Service
@RequiredArgsConstructor
public class WorkPlanStarts {

    private final Subtasks store;
    private final SubtaskScheduler scheduler;
    private final DelegatedSubtaskRepository rows;
    private final WorkPlans plans;
    private final Clock clock;
    private final FollowedModelTiers followedTiers;
    private final SharedQuotaGate quotaGate;
    private final AgentService agents;


    /**
     * 사람이 조건에 답해 계획을 시작한다. 이미 시작한 계획이면 아무것도 하지 않는다. 누르는 것이 새 요청이라 여기서 하루 한도를 보고, 거절하면 계획은 시작 전 그대로다.
     *
     * @throws ApiException 공용 한도를 다 썼고 모든 단계가 쓸 수 있는 자기 구독이 없으면 {@code SHARED_QUOTA_EXHAUSTED}
     */
    public void request(CurrentUser user, Long conversationId, Long workId, Instant plannedAt, Map<String, String> choices) {
        // 모델 선언을 읽을 수 있어 사용자 잠금을 잡기 전에 정한다. 계획을 만든 실행은 계획을 고쳐도 바뀌지 않는다
        AcceptedQuota quota = accountOf(user, requireWork(user, conversationId, workId));
        AcceptedAccount accepted = quota == null ? null : quota.account();
        boolean queued = store.locked(user.id(), now -> {
            List<DelegatedSubtask> work = requireWork(user, conversationId, workId);
            DelegatedSubtask first = work.getFirst();
            if (first.plannedAt() != null && first.status() != SubtaskStatus.PLANNED && first.status() != SubtaskStatus.UNSTARTED) {
                return false;
            }
            WorkPlan plan = requireOpen(user, first, now);
            if (!first.plannedAt().equals(plannedAt)) {
                throw new ApiException(ErrorCode.PLAN_CHANGED, "계획이 바뀌었습니다. 바뀐 계획을 확인해 주세요.");
            }
            String conditions = conditions(plan, choices);
            if (accepted != null) {
                rows.acceptPlan(workId, ResolvedModelTier.scopeOf(accepted.category()), accepted.category());
            }
            queue(work, plan, conditions, true);
            return true;
        });
        if (queued) {
            if (quota != null) {
                quotaGate.accepted(user, quota);
            }
            scheduler.schedule(user.id());
        }
    }


    /**
     * 방금 저장한 버전에 답할 조건이 없으면 시작한다. 같은 도구 호출을 다시 받아도 한 번만 시작한다.
     *
     * @return 대기열에 넣었거나 이미 시작했으면 참
     */
    public boolean automatic(CurrentUser user, Long conversationId, Long workId, String createKey) {
        boolean queued = store.locked(user.id(), now -> {
            List<DelegatedSubtask> work = requireWork(user, conversationId, workId);
            DelegatedSubtask first = work.getFirst();
            if (first.status() != SubtaskStatus.PLANNED) {
                return first.status() != SubtaskStatus.UNSTARTED;
            }
            List<String> edits = first.editKeys();
            if (edits.isEmpty() ? !Objects.equals(first.createKey(), createKey) : !edits.getFirst().equals(createKey)) {
                return false;
            }
            var saved = plans.read(first);
            if (saved.isEmpty() || !saved.get().questions().isEmpty() || first.plannedAt() == null
                || WorkPlan.expired(first.plannedAt(), now) || !plans.openPlace(user, first)) {
                return false;
            }
            queue(work, saved.get(), conditions(saved.get(), Map.of()), false);
            return true;
        });
        if (queued) {
            scheduler.schedule(user.id());
        }
        return queued;
    }


    /**
     * 사람이 시작하는 계획의 모든 단계와 결과가 쓸 계정이다. 계획을 만든 답이 돈 계정이고, 그 자기 구독을 지금 쓸 수 있는지는 보지 않는다. 쓸 수 없으면 공용을 적지 않고 실행이 오류로 멈춘다. 공용이면 하루 한도를 보고
     * 다 썼을 때 자기 구독으로 바꾼다. 그 실행을 모르면 null 이고 정해 두지 않는다. 평가의 계획과 이미 시작한 계획은 한도를 보지 않는다.
     */
    private AcceptedQuota accountOf(CurrentUser user, List<DelegatedSubtask> work) {
        DelegatedSubtask first = work.getFirst();
        AcceptedAccount account = followedTiers.choice(first.originExecutionId(), null).map(choice -> new AcceptedAccount(choice.category())).orElse(null);
        if (account == null || first.evaluation() || first.status() != SubtaskStatus.PLANNED) {
            return account == null ? null : AcceptedQuota.kept(account);
        }
        List<Agent> performers = work.stream().map(DelegatedSubtask::agentId).distinct().map(agents::requireById).toList();
        return quotaGate.accept(user, performers, account);
    }


    /** 확정한 조건을 적고 모든 줄을 함께 대기 상태로 바꾼다. 로그인은 하위 작업이 로그인 화면을 만났을 때 받는다. */
    private void queue(List<DelegatedSubtask> work, WorkPlan plan, String conditions, boolean human) {
        DelegatedSubtask first = work.getFirst();
        Instant startedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        requireAll(rows.startPlan(first.workId(), first.plannedAt(), startedAt.minus(WorkPlan.TTL), startedAt), work.size());
        plans.replace(rows.findByWorkIdOrderBySeqAsc(first.workId()), plan.withStart(conditions, human));
    }


    private List<DelegatedSubtask> requireWork(CurrentUser user, Long conversationId, Long workId) {
        List<DelegatedSubtask> work = rows.findByWorkIdOrderBySeqAsc(workId);
        if (conversationId == null || work.isEmpty() || work.stream().anyMatch(row -> !user.id().equals(row.userId())
            || !conversationId.equals(row.conversationId()))) {
            throw new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "일을 찾을 수 없습니다.");
        }
        return work;
    }


    private WorkPlan requireOpen(CurrentUser user, DelegatedSubtask first, Instant now) {
        if (first.status() != SubtaskStatus.PLANNED || first.plannedAt() == null
            || WorkPlan.expired(first.plannedAt(), now) || !plans.openPlace(user, first)) {
            throw closed();
        }
        return plans.read(first).orElseThrow(WorkPlanStarts::closed);
    }


    private static String conditions(WorkPlan plan, Map<String, String> choices) {
        List<String> conditions = new ArrayList<>(plan.known());
        for (WorkPlan.Question question : plan.questions()) {
            String value = choices == null ? null : choices.get(question.key());
            if (value == null || value.isBlank() || value.codePointCount(0, value.length()) > 100) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "계획의 모든 조건에 100자 이내로 답해 주세요.");
            }
            conditions.add(question.label() + " " + value.strip());
        }
        return String.join(", ", conditions);
    }


    private static void requireAll(int updated, int expected) {
        if (updated != expected) {
            throw closed();
        }
    }


    private static ApiException closed() {
        return new ApiException(ErrorCode.PLAN_CLOSED, "시작할 수 있는 계획이 아닙니다.");
    }
}
