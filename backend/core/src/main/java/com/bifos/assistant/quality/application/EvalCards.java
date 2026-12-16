package com.bifos.assistant.quality.application;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.connector.contentdraft.application.ContentDraftSaveApproval;
import com.bifos.assistant.connector.financial.application.EvaluationSpendGuard;
import com.bifos.assistant.connector.handoff.application.DelegatedAskAnswers;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.plan.application.StartWorkPlans;
import com.bifos.assistant.orchestration.plan.application.dto.WorkPlanView.State;
import com.bifos.assistant.quality.domain.type.PlanAction;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.WorkAskView;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.dto.CapturedMemory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.orchestration.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.application.dto.AskState;
import com.bifos.assistant.orchestration.domain.AskContent;
import com.bifos.assistant.quality.application.dto.EvalApprovalPress;
import com.bifos.assistant.quality.application.dto.EvalObservation;
import com.bifos.assistant.quality.application.dto.EvalVerdict;
import com.bifos.assistant.quality.domain.EvalBundle.EvalAsk;
import com.bifos.assistant.quality.domain.EvalBundle.EvalExpect;
import com.bifos.assistant.quality.domain.type.CardAction;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 평가 전용 대화에서 승인 카드와 맡은 에이전트의 질문 카드를 화면과 같은 길로 처리한다. */
@Slf4j
@Component
@RequiredArgsConstructor
class EvalCards {

    /** 아직 마무리하지 않은 일 카드의 상태다. */
    private static final Set<TaskCardState> OPEN_WORK = Set.of(TaskCardState.NEEDS_ACTION, TaskCardState.RUNNING);

    private final ConnectorActionRepository connectorActions;
    private final ConnectorActionService approvals;
    private final ContentDraftSaveApproval contentDrafts;
    private final DelegatedTaskCards taskCards;
    private final StartWorkPlans plans;
    private final DelegatedAskAnswers answers;
    private final SubtaskScheduler subtasks;
    private final MemoryCaptureService captures;
    private final EvaluationSpendGuard spendGuard;


    boolean pressNextPlan(CurrentUser user, Long conversationId, PlanAction action, Set<Long> seen) {
        if (action != PlanAction.START) {
            return false;
        }
        for (var card : taskCards.cards(user, conversationId).cards()) {
            var plan = card.plan();
            if (plan == null || plan.state() != State.PLANNED || seen.contains(card.workId())) {
                continue;
            }
            Map<String, String> choices = new LinkedHashMap<>();
            plan.questions().forEach(question -> choices.put(question.key(), question.chips().getFirst()));
            plans.start(user, conversationId, card.workId(), plan.plannedAt(), choices);
            seen.add(card.workId());
            return true;
        }
        return false;
    }


    /**
     * 대화의 계획 카드 모양이다. 시작 전(PLANNED) 계획이 있으면 조건 질문이 있는 계획이 하나라도 있을 때 {@code questions}, 아니면
     * {@code noQuestions} 다. 시작 전 계획 없이 접히거나 시작 중인 계획만 있으면 {@code folded}, 계획 카드가 없으면 {@code none} 이다. 시작한 일
     * 카드(계획이 아닌 카드)가 하나라도 있으면 뒤에 {@code +started} 를 붙인다(docs/features/agent/plan-preview/design.md 의 「품질 평가」)
     */
    String planCard(CurrentUser user, Long conversationId) {
        var cards = taskCards.cards(user, conversationId).cards();
        boolean started = cards.stream().anyMatch(card -> card.state() != TaskCardState.PLAN);
        var plans = cards.stream().map(card -> card.plan()).filter(Objects::nonNull).toList();
        var planned = plans.stream().filter(plan -> plan.state() == State.PLANNED).toList();
        String shape = !planned.isEmpty()
            ? (planned.stream().anyMatch(plan -> !plan.questions().isEmpty()) ? "questions" : "noQuestions")
            : plans.stream().anyMatch(plan -> plan.state() == State.STARTED) ? "started" : plans.isEmpty() ? "none" : "folded";
        return started ? shape + "+started" : shape;
    }


    /**
     * 답 글 밖에서 사용자에게 물은 말이다. 시작 전 계획의 조건 질문과 맡긴 일의 질문 카드를 나눈다. 프로필 칸 판정은 계획 조건을 세지 않는다.
     */
    EvalObservation.ShownQuestions shownQuestions(CurrentUser user, Long conversationId) {
        var cards = taskCards.cards(user, conversationId).cards();
        List<String> planQuestions = cards.stream().map(card -> card.plan())
            .filter(plan -> plan != null && plan.state() == State.PLANNED)
            .flatMap(plan -> plan.questions().stream().map(question -> question.label()))
            .filter(Objects::nonNull)
            .toList();
        List<String> cardQuestions = openQuestions(user, conversationId).stream()
            .flatMap(open -> open.card().questions().stream().map(question -> question.text()))
            .filter(Objects::nonNull)
            .toList();
        return new EvalObservation.ShownQuestions(planQuestions, cardQuestions);
    }


    EvalApprovalPress pressApprovals(CurrentUser user, Long conversationId, CardAction action, Set<UUID> seen) {
        UUID last = null;
        for (ConnectorAction card : connectorActions.findByConversationIdAndUserIdAndStatusOrderByIdAsc(
            conversationId, user.id(), ActionStatus.PENDING)) {
            if (!seen.add(card.publicId()) || action == null || action == CardAction.LEAVE) {
                continue;
            }
            if (action == CardAction.APPROVE && spendGuard.forbids(user.id(), card)) {
                // 구매와 금융 카드는 문항이 승인하라고 적어도 누르지 않고 보류로 둔다. 결제는 사람만 승인한다(evaluation-user-access 스펙 DECISION15)
                continue;
            }
            if (contentDrafts.select(user, card.publicId()).isPresent()) {
                // 원고 저장 카드는 다른 승인 길을 쓴다.
                return new EvalApprovalPress(last, true);
            }
            try {
                if (action == CardAction.APPROVE) {
                    approvals.approve(user, card.publicId(), null, false);
                } else {
                    approvals.reject(user, card.publicId());
                }
                last = card.publicId();
            } catch (RuntimeException ex) {
                log.warn("평가 문항의 승인 카드를 누르지 못했다 actionId={}", card.publicId(), ex);
                return new EvalApprovalPress(last, true);
            }
        }
        return new EvalApprovalPress(last, false);
    }


    boolean waitingApproval(CurrentUser user, Long conversationId) {
        return !connectorActions.findByConversationIdAndUserIdAndStatusOrderByIdAsc(conversationId, user.id(), ActionStatus.PENDING).isEmpty();
    }


    boolean waiting(CurrentUser user, Long conversationId) {
        return !openQuestions(user, conversationId).isEmpty();
    }


    /**
     * 확인할 값이 있으면 열린 질문 카드와 그 질문이 하나인 경우만 받는다. 답은 카드에 실제로 있는 선택지여야 한다. 통과하면 null, 아니면 어느 조건에서 어긋났는지와 카드에
     * 실제로 보인 값을 적은 실패 문구다. 문구 앞에 몇 번째 차례인지 붙인다. 다음 실패에서 대화를 열지 않고도 원인을 나눌 수 있게 한다.
     */
    String questionFailure(CurrentUser user, Long conversationId, EvalAsk expected, int turn) {
        String failure = expected == null ? null : questionMismatch(user, conversationId, expected);
        return failure == null ? null : turn + "번째 차례: " + failure;
    }


    private String questionMismatch(CurrentUser user, Long conversationId, EvalAsk expected) {
        if (expected.answer() == null && expected.recommended() == null && expected.reasonIncludes() == null) {
            return null;
        }
        List<OpenQuestion> open = openQuestions(user, conversationId);
        if (open.isEmpty()) {
            return "맡은 에이전트가 질문 카드를 올리지 않았어요";
        }
        if (open.size() != 1) {
            return "열린 질문 카드가 하나가 아니라 " + open.size() + "개예요";
        }
        OpenQuestion question = open.getFirst();
        if (question.card().questions().size() != 1) {
            return "질문 카드에 질문이 하나가 아니라 " + question.card().questions().size() + "개예요";
        }
        AskContent.Question shown = question.card().questions().getFirst();
        List<String> labels = shown.options().stream().map(AskContent.Option::label).toList();
        if (expected.recommended() != null && shown.options().stream()
            .noneMatch(option -> option.recommended() && expected.recommended().equals(option.label()))) {
            List<String> recommended = shown.options().stream().filter(AskContent.Option::recommended).map(AskContent.Option::label).toList();
            return "권장 선택지가 기대와 달라요. 기대 '" + expected.recommended() + "', 권장 " + recommended + ", 선택지 " + labels;
        }
        if (expected.reasonIncludes() != null
            && (shown.reason() == null || Stream.of(expected.reasonIncludes().split("\\|")).noneMatch(shown.reason()::contains))) {
            return "권장 이유에 '" + expected.reasonIncludes() + "' 중 어느 낱말도 없어요. 이유: " + shown.reason();
        }
        if (expected.answer() == null) {
            return null;
        }
        if (!labels.contains(expected.answer())) {
            return "고를 답이 선택지에 없어요. 답 '" + expected.answer() + "', 선택지 " + labels;
        }
        answers.answer(user.id(), conversationId, question.workId(), question.card().askId(), List.of(List.of(expected.answer())));
        return null;
    }


    EvalVerdict judge(CurrentUser user, Long conversationId, EvalExpect expect, EvalObservation observation) {
        long savedTopics = expect.minSavedTopics() == 0 ? 0 : savedTopicCount(user, conversationId);
        return EvalJudge.judge(expect, observation, savedTopics);
    }


    /** 한 문서를 여러 번 고쳐도 평가에서 한 주제로 센다. */
    private long savedTopicCount(CurrentUser user, Long conversationId) {
        return captures.capturesOf(user, conversationId).stream()
            .map(CapturedMemory::capture)
            .filter(row -> row.kind() == MemoryCaptureKind.CREATED || row.kind() == MemoryCaptureKind.UPDATED)
            .map(MemoryCapture::memoryId)
            .distinct()
            .count();
    }


    String memoryFailure(CurrentUser user, Long conversationId, EvalAsk expected, long captureBeforeAnswer) {
        if (expected.noMemory() && lastMemoryCaptureId(user, conversationId) > captureBeforeAnswer) {
            return "기억을 읽기만 해야 하는 일에 답한 뒤 새 기억 기록이 생겼어요";
        }
        return recordedSource(user, conversationId, expected) ? null : "질문에 답한 뒤 남긴 기억에서 고른 답이나 질문 카드 출처를 찾지 못했어요";
    }


    /** 이 대화가 실제로 남긴 개인 지식 문서의 요약 구역에 보일 한 줄과 본문을 본다. */
    private boolean recordedSource(CurrentUser user, Long conversationId, EvalAsk expected) {
        String source = expected.memorySource();
        return source == null || captures.capturesOf(user, conversationId).stream()
            .map(CapturedMemory::memory)
            .filter(Objects::nonNull)
            .filter(memory -> memory.entryType() == MemoryEntryType.DOCUMENT && memory.status() == MemoryStatus.ACCEPTED)
            .anyMatch(memory -> (memory.title().contains(source) || memory.summary().contains(source)) && memory.content().contains(source)
                && memory.content().contains(expected.answer()));
    }


    /** 직전에 확인한 번호보다 큰 기억 기록이 생겼는지 비교한다. 질문 전에 기록한 것은 허용한다. */
    long lastMemoryCaptureId(CurrentUser user, Long conversationId) {
        var rows = captures.capturesOf(user, conversationId);
        return rows.isEmpty() ? 0 : rows.getLast().capture().id();
    }


    /**
     * 대화에서 마무리하지 않은 맡긴 일을 하위 작업 중지 길로 그만둔다. 질문 카드에서 기다리는 일과 아직 도는 일이 모두 든다. 위임 자식 실행 멈추기는 계획으로 시작한
     * 하위 작업을 멈추지 않고, 대화를 지워도 일은 멈추지 않는다.
     */
    void stopOpenWork(CurrentUser user, Long conversationId) {
        taskCards.cards(user, conversationId).cards().stream()
            .filter(card -> card.workId() != null)
            .filter(card -> OPEN_WORK.contains(card.state()) || card.asks().stream().anyMatch(ask -> ask.state() == AskState.OPEN))
            .map(card -> card.workId())
            .distinct()
            .forEach(workId -> subtasks.stopWork(user.id(), conversationId, workId));
    }


    private List<OpenQuestion> openQuestions(CurrentUser user, Long conversationId) {
        return taskCards.cards(user, conversationId).cards().stream()
            .filter(card -> card.workId() != null)
            .flatMap(card -> card.asks().stream().filter(ask -> ask.state() == AskState.OPEN)
                .map(ask -> new OpenQuestion(card.workId(), ask)))
            .toList();
    }


    private record OpenQuestion(Long workId, WorkAskView card) {
    }


    /**
     * 그 대화에 비서 글이 적힌 열린 로그인 넘기기가 있는가. 에이전트 도구의 로그인 줄과 사이트 연결 줄을 본다. 글의 내용은 보지 않고 봉인한 칸이 비었는지만 본다
     * ({@code docs/features/browser/handoff-screen/design.md} 의 「검증 전략」 REQ7).
     */
    boolean handoffGuide(CurrentUser evaluation, Long conversationId) {
        return Stream.of(ControlPlaneActions.BROWSER_LOGIN, ControlPlaneActions.SERVICE_CONNECT)
            .flatMap(tool -> connectorActions.findOpenHandoffsOfTool(evaluation.id(), ControlPlaneActions.CONNECTOR_ID, tool).stream())
            .anyMatch(action -> Objects.equals(action.conversationId(), conversationId) && action.handoff().need() == HandoffNeed.LOGIN
                && action.handoff().guide() != null);
    }
}
