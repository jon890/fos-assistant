package com.bifos.assistant.orchestration.plan.application;

import com.bifos.assistant.orchestration.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.application.Subtasks;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.domain.WorkPlan;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.infra.SubtaskTexts;
import com.bifos.assistant.orchestration.plan.application.dto.AutomaticPlanStart;
import com.bifos.assistant.orchestration.plan.application.dto.LoginStart;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/** 시작 요청과 계획 줄의 전이를 사용자 잠금 안에서 일관되게 처리한다. */
@Service
@RequiredArgsConstructor
public class WorkPlanStarts {

    private final Subtasks store;
    private final SubtaskScheduler scheduler;
    private final DelegatedSubtaskRepository rows;
    private final SubtaskTexts texts;
    private final WorkPlans plans;
    private final Clock clock;


    private record Started(boolean queued, LoginStart login) {
    }


    /** 로그인 turn 예약은 시작 시각을 기록하기 전에 사용자 잠금 안에서 실행한다. */
    public Optional<LoginStart> request(CurrentUser user, Long conversationId, Long workId, Instant plannedAt,
        Map<String, String> choices, Runnable reserveTurn) {
        Started started = store.locked(user.id(), now -> {
            List<DelegatedSubtask> work = requireWork(user, conversationId, workId);
            DelegatedSubtask first = work.getFirst();
            if (first.plannedAt() != null && first.status() != SubtaskStatus.PLANNED && first.status() != SubtaskStatus.UNSTARTED) {
                return new Started(false, null);
            }
            WorkPlan plan = requireOpen(user, first, now);
            if (first.startRequestedAt() != null) {
                return new Started(false, null);
            }
            if (!first.plannedAt().equals(plannedAt)) {
                throw new ApiException(ErrorCode.PLAN_CHANGED, "계획이 바뀌었습니다. 바뀐 계획을 확인해 주세요.");
            }
            return prepare(work, plan, conditions(plan, choices), reserveTurn, true);
        });
        if (started.queued()) {
            scheduler.schedule(user.id());
        }
        return Optional.ofNullable(started.login());
    }


    /** 방금 저장한 버전에 답할 조건이 없으면 시작한다. 같은 도구 호출을 다시 받아도 한 번만 시작 요청을 적는다. */
    public AutomaticPlanStart automatic(CurrentUser user, Long conversationId, Long workId, String createKey) {
        AutomaticPlanStart started = store.locked(user.id(), now -> {
            List<DelegatedSubtask> work = requireWork(user, conversationId, workId);
            DelegatedSubtask first = work.getFirst();
            if (first.status() != SubtaskStatus.PLANNED) {
                return new AutomaticPlanStart(first.status() != SubtaskStatus.UNSTARTED, false, null, false);
            }
            if (first.startRequestedAt() != null) {
                return new AutomaticPlanStart(false, true, null, false);
            }
            List<String> edits = first.editKeys();
            if (edits.isEmpty() ? !Objects.equals(first.createKey(), createKey) : !edits.getFirst().equals(createKey)) {
                return new AutomaticPlanStart(false, false, null, false);
            }
            var saved = plans.read(first);
            if (saved.isEmpty()) {
                return new AutomaticPlanStart(false, false, null, false);
            }
            WorkPlan plan = saved.get();
            if (!AgentExecution.LAST_CHOICE_INTAKE && plan.purchasePreparation()) {
                return new AutomaticPlanStart(false, false, null, true);
            }
            if (!plan.questions().isEmpty() || first.plannedAt() == null
                || WorkPlan.expired(first.plannedAt(), null, now) || !plans.openPlace(user, first)) {
                return new AutomaticPlanStart(false, false, null, false);
            }
            Started prepared = prepare(work, plan, conditions(plan, Map.of()), () -> {
            }, false);
            return new AutomaticPlanStart(prepared.queued(), prepared.login() != null, prepared.login(), false);
        });
        if (started.queued()) {
            scheduler.schedule(user.id());
        }
        return started;
    }


    /** 미뤄 둔 로그인 확인을 열기 전 같은 계획이 아직 열려 있는지 본다. */
    public boolean awaitsLogin(CurrentUser user, Long conversationId, LoginStart start) {
        return store.locked(user.id(), now -> {
            DelegatedSubtask first = requireWork(user, conversationId, start.workId()).getFirst();
            return first.status() == SubtaskStatus.PLANNED && start.requestedAt().equals(first.startRequestedAt())
                && !WorkPlan.expired(first.plannedAt(), first.startRequestedAt(), now) && plans.openPlace(user, first);
        });
    }


    private Started prepare(List<DelegatedSubtask> work, WorkPlan plan, String conditions, Runnable reserveTurn, boolean human) {
        DelegatedSubtask first = work.getFirst();
        Long workId = first.workId();
        if (plan.loginCheck()) {
            reserveTurn.run();
        }
        Instant requestedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        requireAll(rows.requestPlanStart(workId, first.plannedAt(), requestedAt.minus(WorkPlan.TTL), requestedAt), work.size());
        replace(workId, plan.withStart(conditions, null, human));
        if (plan.loginCheck()) {
            return new Started(false, new LoginStart(workId, first.originExecutionId(), requestedAt));
        }
        requireAll(rows.queuePlan(workId, requestedAt, requestedAt.minus(WorkPlan.TTL), requestedAt), work.size());
        return new Started(true, null);
    }


    /** 비서가 로그인 확인을 끝낸 계획을 대기 상태로 바꾼다. */
    public SubtaskStatus afterLogin(CurrentUser user, Long conversationId, Long workId, Long executionId) {
        StartedAfterLogin result = store.locked(user.id(), now -> {
            List<DelegatedSubtask> work = requireWork(user, conversationId, workId);
            DelegatedSubtask first = work.getFirst();
            if (first.plannedAt() != null && first.status() != SubtaskStatus.PLANNED && first.status() != SubtaskStatus.UNSTARTED) {
                return new StartedAfterLogin(first.status(), false);
            }
            WorkPlan plan = requireOpen(user, first, now);
            if (!plan.loginCheck() || first.startRequestedAt() == null || executionId == null || !executionId.equals(plan.loginExecutionId())) {
                throw new ApiException(ErrorCode.PLAN_CLOSED, "로그인 확인을 기다리는 계획만 시작할 수 있다.");
            }
            requireAll(rows.queuePlan(workId, first.startRequestedAt(), now.minus(WorkPlan.TTL), now), work.size());
            return new StartedAfterLogin(SubtaskStatus.WAITING, true);
        });
        if (result.queued()) {
            scheduler.schedule(user.id());
        }
        return result.status();
    }


    private record StartedAfterLogin(SubtaskStatus status, boolean queued) {
    }


    /** 현재 로그인 turn 이 만든 카드가 이어 갈 계획을 찾는다. 다른 질문의 turn 은 대상이 아니다. */
    public Optional<LoginStart> forLoginCard(Long userId, Long conversationId, Long executionId) {
        return rows.findByUserIdAndConversationIdOrderByWorkIdAscSeqAsc(userId, conversationId).stream()
            .filter(row -> row.id().equals(row.workId()) && row.status() == SubtaskStatus.PLANNED && row.startRequestedAt() != null)
            .filter(row -> plans.read(row).map(plan -> Objects.equals(plan.loginExecutionId(), executionId)).orElse(false))
            .findFirst().map(row -> new LoginStart(row.workId(), row.originExecutionId(), row.startRequestedAt()));
    }


    /** 다시 이어 가는 turn 이 만든 로그인 카드를 같은 시작 요청과 연결한다. */
    public void loginExecution(Long userId, LoginStart start, Long executionId) {
        store.locked(userId, now -> {
            loginPlan(userId, start).ifPresent(plan -> replace(start.workId(), plan.withStart(plan.conditions(), executionId, plan.startedByHuman())));
            return null;
        });
    }


    /** 로그인 카드도 작업 시작도 없이 끝난 시작 요청을 되돌린다. */
    public void reset(Long userId, LoginStart start) {
        reset(userId, start, false);
    }


    /** 프로세스에만 미뤄 두었던 자동 로그인 확인은 재시작 뒤 계획 카드에서 다시 진행할 수 있게 한다. */
    @EventListener(ApplicationReadyEvent.class)
    public void resetUnclaimedAutomaticLogins() {
        rows.findByStatusAndStartRequestedAtIsNotNull(SubtaskStatus.PLANNED).stream()
            .filter(row -> row.id().equals(row.workId()))
            .forEach(row -> reset(row.userId(), new LoginStart(row.workId(), row.originExecutionId(), row.startRequestedAt()), true));
    }


    private void reset(Long userId, LoginStart start, boolean unclaimedAutomaticOnly) {
        store.locked(userId, now -> {
            loginPlan(userId, start).filter(plan -> !unclaimedAutomaticOnly || !plan.humanStarted() && plan.loginExecutionId() == null)
                .ifPresent(plan -> {
                    if (rows.resetPlanStart(start.workId(), start.requestedAt(), now) > 0) {
                        replace(start.workId(), plan.withStart(null, null, null));
                    }
                });
            return null;
        });
    }


    private Optional<WorkPlan> loginPlan(Long userId, LoginStart start) {
        return rows.findById(start.workId())
            .filter(row -> userId.equals(row.userId()) && row.status() == SubtaskStatus.PLANNED
                && start.requestedAt().equals(row.startRequestedAt()))
            .flatMap(plans::read);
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
            || WorkPlan.expired(first.plannedAt(), first.startRequestedAt(), now) || !plans.openPlace(user, first)) {
            throw closed();
        }
        return plans.read(first).orElseThrow(WorkPlanStarts::closed);
    }


    private void replace(Long workId, WorkPlan plan) {
        String json = plans.write(plan);
        rows.findByWorkIdOrderBySeqAsc(workId).forEach(row -> texts.replacePlan(row, json));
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
