package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import org.springframework.beans.factory.ObjectProvider;
import com.bifos.assistant.connector.approval.application.port.PaymentFlowHooks;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.lock.application.BrowserTurnSeats;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwner;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.application.dto.AgentLabel;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryReads;
import com.bifos.assistant.chat.delivery.domain.ResultDelivery;
import com.bifos.assistant.chat.delivery.domain.type.DeliveryStatus;
import com.bifos.assistant.chat.turn.application.dto.DelegationLineStatus;
import com.bifos.assistant.chat.turn.application.port.DelegationSubtaskStates;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.connector.handoff.application.dto.DeliveryRef;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineView;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskWaitRead;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskReportView;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardProgress;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.connector.handoff.application.dto.WorkAskView;
import com.bifos.assistant.connector.handoff.application.dto.WorkCardsView;
import com.bifos.assistant.connector.handoff.domain.TaskActionRow;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.connector.offer.application.dto.OfferWaitLine;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.dto.DelegatedAskView;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkSubtaskView;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.work.application.WorkPlans;
import com.bifos.assistant.orchestration.work.application.dto.WorkPlanView;
import com.bifos.assistant.usage.execution.application.ExecutionProgress;
import com.bifos.assistant.usage.execution.application.dto.ConnectorToolName;
import com.bifos.assistant.usage.execution.application.dto.SubtaskStepTally;
import com.bifos.assistant.usage.execution.application.port.ConnectorToolNames;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.dto.OpenableConversationLabel;
import com.bifos.assistant.browser.lock.application.dto.BrowserHeldBy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 일 하나를 카드 하나로 만든다(docs/features/agent/multi-task-card/design.md 의 「카드 응답」). 줄 상태와 카드 상태는 {@link WorkCardState} 가 계산한다.
 * 맡긴 일 카드는 {@link DelegatedTaskCards} 가 만들고, 하위 작업 실행과 그 판정 줄을 이 클래스에 넘긴다.
 */
@Component
@RequiredArgsConstructor
class WorkTaskCards {

    /** 붙잡힌 화면을 기다리는 줄의 글이다(browser-single-screen 설계 「PR2 화면과 API」). */
    private static final String HELD_TEXT = "다른 작업이 확인을 기다리며 브라우저를 붙잡고 있어요";

    private final WorkViews works;
    private final ConnectorSubtaskWaits waits;
    private final ResultDeliveryReads deliveries;
    private final AgentService agents;
    private final ExecutionProgress progress;
    private final ConnectorToolNames toolNames;
    private final BrowserTurns browserTurns;
    private final BrowserOwnership owners;
    private final BrowserTurnSeats seats;
    private final ConversationAccess conversations;
    private final DelegatedAsks asks;
    private final WorkPlans plans;
    private final SubtaskOfferWaits offerWaits;
    private final ObjectProvider<PaymentFlowHooks> paymentHooks;
    private final LoginReopens reopens;


    /**
     * 그 대화의 일 카드다. 하위 작업이 둘 이상인 일은 늘 카드다. 하나인 일은 넘기기나 승인 줄, 열린 질문이 있거나 일을 만든 뒤 {@code cardAfter} 가 지났을 때
     * 카드다(docs/features/agent/delegated-ask/spec.md 의 DECISION15). 계획으로 만든 일은 저장한 즉시 카드이고, 시작하지 않았으면 상태가
     * {@code PLAN} 이다(docs/features/agent/plan-preview/design.md 의 「카드 응답」).
     *
     * @param runs 하위 작업 실행과 그 아래 실행({@code subtask_id} 가 있다)
     * @param rows 그 실행들이 낸 판정 줄
     */
    WorkCardsView build(Long userId, Long conversationId, List<AgentExecution> runs, List<TaskActionRow> rows, Instant now, Duration cardAfter) {
        List<WorkSubtaskView> all = works.of(userId, conversationId);
        if (all.isEmpty()) {
            return new WorkCardsView(List.of(), null);
        }
        LineInputs inputs = lineInputs(all, runs, rows);
        var rowsBySubtask = inputs.rows();
        var offersBySubtask = inputs.offers();
        var asksBySubtask = inputs.asks();
        Map<Long, ResultDelivery> byWork = deliveries.byWork(conversationId);
        Set<Long> agentIds = new LinkedHashSet<>(all.stream().map(WorkSubtaskView::agentId).toList());
        asksBySubtask.values().forEach(list -> list.forEach(ask -> agentIds.add(ask.agentId())));
        Map<Long, Agent> labels = agents.byIds(List.copyOf(agentIds));
        Map<Long, WorkPlanView> planned = plans.views(userId, conversationId).stream()
            .collect(Collectors.toMap(WorkPlanView::workId, view -> view));
        Map<Long, List<WorkSubtaskView>> grouped = all.stream()
            .collect(Collectors.groupingBy(WorkSubtaskView::workId, LinkedHashMap::new, Collectors.toList()));
        List<List<WorkSubtaskView>> shown = new ArrayList<>();
        List<TaskCardView> cards = new ArrayList<>();
        Instant recheckAt = null;
        for (List<WorkSubtaskView> work : grouped.values()) {
            WorkSubtaskView first = work.getFirst();
            boolean hasRows = work.stream().anyMatch(line -> !rowsBySubtask.getOrDefault(line.subtaskId(), List.of()).isEmpty()
                || offersBySubtask.containsKey(line.subtaskId())
                || asksBySubtask.getOrDefault(line.subtaskId(), List.of()).stream().anyMatch(DelegatedAskView::open));
            Instant cardAt = first.queuedAt().plus(cardAfter);
            // 하나인 일은 30초 안에 성공했으면 카드로 만들지 않는다. 지금 맡긴 일 카드의 기준(slow)과 같다(스펙 DECISION12).
            // 실패했거나 결과를 다시 전달해야 하면 카드가 그 사실과 다시 전달 단추를 보인다
            boolean quick = first.workFinishedAt() != null && first.workFinishedAt().isBefore(cardAt)
                && work.stream().allMatch(line -> line.status() == SubtaskStatus.SUCCEEDED)
                && (byWork.get(first.workId()) == null || !byWork.get(first.workId()).status().retryable());
            if (work.size() < 2 && !hasRows && !planned.containsKey(first.workId()) && (now.isBefore(cardAt) || quick)) {
                if (first.workFinishedAt() == null) {
                    recheckAt = recheckAt == null || cardAt.isBefore(recheckAt) ? cardAt : recheckAt;
                }
                continue;
            }
            shown.add(work);
        }
        Map<Long, SubtaskStepTally> steps = progress.stepTallies(shown.stream().flatMap(List::stream).map(WorkSubtaskView::subtaskId).toList());
        for (List<WorkSubtaskView> work : shown) {
            cards.add(card(userId, work, inputs, byWork.get(work.getFirst().workId()), labels, steps,
                planned.get(work.getFirst().workId())));
        }
        List<Long> failedAnswers = cards.stream().filter(card -> card.state() == TaskCardState.FAILED)
            .map(TaskCardView::resultExecutionId).filter(Objects::nonNull).distinct().toList();
        Set<Long> confirmed = deliveries.ownedAnswers(userId, conversationId, failedAnswers);
        cards.replaceAll(card -> card.state() == TaskCardState.FAILED && card.resultExecutionId() != null && !confirmed.contains(card.resultExecutionId())
            ? card.withResultExecutionId(null) : card);
        return new WorkCardsView(cards, recheckAt);
    }


    /** 카드가 아직 보이지 않는 하위 작업도 같은 규칙으로 상태를 읽는다. */
    Map<Long, DelegationSubtaskStates.State> delegationStates(Long userId, Long conversationId, Set<Long> subtaskIds,
        List<AgentExecution> runs, List<TaskActionRow> rows) {
        List<WorkSubtaskView> all = works.of(userId, conversationId);
        List<WorkSubtaskView> requested = all.stream().filter(line -> subtaskIds.contains(line.subtaskId())).toList();
        if (requested.isEmpty()) {
            return Map.of();
        }
        LineInputs inputs = lineInputs(requested, runs, rows);
        Map<Long, SubtaskStatus> previous = dependencyStatuses(all);
        return requested.stream().collect(Collectors.toMap(WorkSubtaskView::subtaskId, line -> new DelegationSubtaskStates.State(delegationStatus(readLine(userId, line, previous, inputs).state()), line.currentExecutionId())));
    }


    private static DelegationLineStatus delegationStatus(SubtaskLineState state) {
        return switch (state) {
            case RUNNING, QUEUED, WAITING_PREVIOUS -> DelegationLineStatus.RUNNING;
            case NEEDS_ACTION -> DelegationLineStatus.WAITING;
            case BROWSER_WAIT -> DelegationLineStatus.BROWSER_WAIT;
            case TIMED_OUT -> DelegationLineStatus.TIMED_OUT;
            case SUCCEEDED -> DelegationLineStatus.SUCCEEDED;
            case FAILED, SKIPPED -> DelegationLineStatus.FAILED;
            case STOPPED -> DelegationLineStatus.CANCELLED;
        };
    }


    private LineInputs lineInputs(List<WorkSubtaskView> lines, List<AgentExecution> runs, List<TaskActionRow> rows) {
        Map<Long, AgentExecution> runById = runs.stream().collect(Collectors.toMap(AgentExecution::id, run -> run, (a, b) -> a));
        Map<Long, List<TaskActionRow>> rowsBySubtask = new LinkedHashMap<>();
        for (TaskActionRow row : rows) {
            AgentExecution origin = runById.get(row.originExecutionId());
            if (origin != null && origin.subtaskId() != null) {
                rowsBySubtask.computeIfAbsent(origin.subtaskId(), id -> new ArrayList<>()).add(row);
            }
        }
        Map<Long, OfferWaitLine> offers = offerWaits.lines(lines.stream().map(WorkSubtaskView::subtaskId).toList());
        Map<Long, List<DelegatedAskView>> questions = asks.views(runById.keySet(), lines).stream()
            .collect(Collectors.groupingBy(DelegatedAskView::subtaskId));
        return new LineInputs(runById, rowsBySubtask, offers, questions);
    }


    private record LineInputs(Map<Long, AgentExecution> runs, Map<Long, List<TaskActionRow>> rows,
        Map<Long, OfferWaitLine> offers, Map<Long, List<DelegatedAskView>> asks) {
    }

    private record LineRead(SubtaskLineState state, SubtaskWaitRead waiting) {
    }


    /** 로그인 그만두기로 그 줄만 그만둔 앞 줄은, 뒤 줄이 이어 갈 수 있도록 끝난 앞 작업으로 본다. */
    private static Map<Long, SubtaskStatus> dependencyStatuses(List<WorkSubtaskView> lines) {
        return lines.stream().collect(Collectors.toMap(WorkSubtaskView::subtaskId, WorkSubtaskView::statusForDependents));
    }


    private LineRead readLine(Long userId, WorkSubtaskView line, Map<Long, SubtaskStatus> statuses, LineInputs inputs) {
        Long id = line.subtaskId();
        List<SubtaskStatus> previous = line.dependsOn().stream().map(statuses::get).filter(Objects::nonNull).toList();
        OfferWaitLine offers = inputs.offers().get(id);
        AgentExecution current = inputs.runs().get(line.currentExecutionId());
        SubtaskWaitRead waiting = line.status() == SubtaskStatus.PAUSED && current != null ? waits.read(id, current.startedAt()) : null;
        boolean needsAction = (waiting != null ? waiting.state().human()
            : inputs.rows().getOrDefault(id, List.of()).stream().anyMatch(TaskActionRow::needsAction))
            || inputs.asks().getOrDefault(id, List.of()).stream().anyMatch(DelegatedAskView::open)
            || offers != null && offers.human();
        SubtaskLineState state = WorkCardState.line(line.status(), previous, needsAction, offers != null && offers.timedOut());
        if (state == SubtaskLineState.BROWSER_WAIT && seats.gaveUp(userId, BrowserTurnKeys.subtask(id))) {
            state = SubtaskLineState.TIMED_OUT;
        }
        return new LineRead(state, waiting);
    }


    /** 브라우저 대기 줄의 한 줄을 차례 줄에서 읽은 앞에 선 수로 바꾼다(설계 「브라우저 차례(PR3)」). */
    private Map<Long, TaskCardProgress> withBrowserWaits(Long userId, Map<Long, SubtaskLineState> lineStates,
        Map<Long, TaskCardProgress> progress) {
        Map<Long, TaskCardProgress> lines = new LinkedHashMap<>(progress);
        lineStates.forEach((subtaskId, lineState) -> {
            if (lineState != SubtaskLineState.BROWSER_WAIT) {
                return;
            }
            String key = BrowserTurnKeys.subtask(subtaskId);
            // 다른 일이 확인을 기다리며 화면을 붙잡았으면 그 대화의 링크를 보인다(browser-single-screen 스펙 DECISION24)
            Optional<BrowserHeldBy> held = seats.heldBy(userId, key);
            if (held.isPresent()) {
                Optional<OpenableConversationLabel> label = conversations.openableLabel(userId, held.get().conversationId());
                UUID conversation = label.map(OpenableConversationLabel::publicId).orElse(null);
                String text = label.map(OpenableConversationLabel::title)
                    .map(title -> "‘" + title + "’ 대화의 작업이 확인을 기다리며 브라우저를 붙잡고 있어요").orElse(HELD_TEXT);
                lines.put(subtaskId, new TaskCardProgress(text, null, null,
                    new TaskCardProgress.BrowserWait(TaskCardProgress.BrowserWait.HELD, 0, conversation)));
                return;
            }
            boolean human = owners.owner(browserTurns.seat(new BrowserKey(userId, key))) == BrowserOwner.HUMAN;
            int ahead = browserTurns.ahead(userId, key).orElse(0);
            lines.put(subtaskId, new TaskCardProgress(BrowserTurnRequests.waitingText(ahead, human), null, null,
                new TaskCardProgress.BrowserWait(human ? TaskCardProgress.BrowserWait.HUMAN : TaskCardProgress.BrowserWait.OTHER, human ? 0 : ahead, null)));
        });
        return lines;
    }


    private TaskCardView card(
        Long userId,
        List<WorkSubtaskView> work,
        LineInputs inputs,
        ResultDelivery delivery,
        Map<Long, Agent> labels,
        Map<Long, SubtaskStepTally> steps,
        WorkPlanView planView) {
        WorkSubtaskView first = work.getFirst();
        var rowsBySubtask = inputs.rows();
        var asksBySubtask = inputs.asks();
        var offersBySubtask = inputs.offers();
        var runById = inputs.runs();
        Map<Long, SubtaskStatus> statuses = dependencyStatuses(work);
        Map<Long, SubtaskLineState> lineStates = new LinkedHashMap<>();
        Map<Long, SubtaskWaitRead> waiting = new LinkedHashMap<>();
        for (WorkSubtaskView line : work) {
            LineRead read = readLine(userId, line, statuses, inputs);
            lineStates.put(line.subtaskId(), read.state());
            if (read.waiting() != null) {
                waiting.put(line.subtaskId(), read.waiting());
            }
        }
        boolean stopped = first.workStoppedAt() != null;
        // 모두 실패한 일도 결과 답이 열려 비서가 못 한 까닭을 받는다(설계 「일 하나의 결과 답」)
        boolean answered = first.workFinishedAt() != null && !stopped && !"LOGIN_EXPIRED".equals(first.workFinishReason())
            && (first.startFailurePending() || delivery != null || work.stream().anyMatch(line -> SubtaskStatus.answerable(line.status(), line.currentExecutionId())));
        // 묶음 없이 결과를 전했다고 적힌 일은 맡긴 답이 도구 응답으로 받아 갔다(스펙 DECISION25)
        boolean receivedByAnswer = answered && !first.startFailurePending() && delivery == null && receivedInTurn(work, runById);
        boolean summarizing = answered && !receivedByAnswer
            && (delivery == null || delivery.status() == DeliveryStatus.DELIVERING);
        WorkPlanView.Plan plan = planView == null ? null : planView.plan();
        TaskCardState state = plan != null && plan.state() != WorkPlanView.State.STARTED ? TaskCardState.PLAN : TaskCardStates.withPayment(WorkCardState.card(lineStates.values(), stopped, summarizing,
            work.stream().allMatch(line -> line.status().terminal()) && work.stream().anyMatch(line -> line.status() == SubtaskStatus.LOGIN_EXPIRED)),
            work.stream().flatMap(line -> rowsBySubtask.getOrDefault(line.subtaskId(), List.of()).stream()).toList(), paymentHooks);
        Map<Long, TaskCardProgress> lineProgress = withBrowserWaits(userId, lineStates, progressOf(work, lineStates, runById));
        List<SubtaskLineView> lines = new ArrayList<>();
        List<UUID> handoffIds = new ArrayList<>();
        List<UUID> approvalIds = new ArrayList<>();
        List<WorkAskView> cardAsks = new ArrayList<>();
        for (WorkSubtaskView line : work) {
            List<TaskActionRow> its = rowsBySubtask.getOrDefault(line.subtaskId(), List.of());
            var active = waiting.get(line.subtaskId());
            List<UUID> handoffs = active != null ? active.openCards() : its.stream().filter(TaskActionRow::openHandoff).map(TaskActionRow::publicId).toList();
            List<UUID> approvals = active != null ? active.approvals() : its.stream()
                .filter(row -> row.shownApproval() || state == TaskCardState.STOPPED && row.status() == ActionStatus.REJECTED
                    && ConnectorActionService.TASK_STOPPED.equals(row.errorCode()))
                .map(TaskActionRow::publicId)
                .toList();
            List<WorkAskView> lineAsks = asksBySubtask.getOrDefault(line.subtaskId(), List.of()).stream()
                .map(ask -> new WorkAskView(ask.askId(), AgentLabel.of(labels.get(ask.agentId())), ask.questions(), ask.state(),
                    ask.closedReason(), ask.answers(), ask.askedAt()))
                .toList();
            SubtaskStepTally tally = steps.get(line.subtaskId());
            handoffIds.addAll(handoffs);
            approvalIds.addAll(approvals);
            cardAsks.addAll(lineAsks);
            lines.add(new SubtaskLineView(line.subtaskId(), line.name(), AgentLabel.of(labels.get(line.agentId())),
                lineStates.get(line.subtaskId()), lineProgress.get(line.subtaskId()), handoffs, approvals,
                offersBySubtask.containsKey(line.subtaskId()) ? offersBySubtask.get(line.subtaskId()).offerIds() : List.of(), lineAsks,
                SubtaskReportView.from(line.report()), tally == null ? 0L : tally.steps(), tally == null ? null : tally.lastAt(),
                line.loginExpiredSubtaskId(), line.status() == SubtaskStatus.LOGIN_EXPIRED ? SubtaskLineView.TIMED_OUT_LOGIN
                    : line.status() == SubtaskStatus.BROWSER_WAIT && lineStates.get(line.subtaskId()) == SubtaskLineState.TIMED_OUT
                        ? SubtaskLineView.TIMED_OUT_BROWSER : null,
                line.status() == SubtaskStatus.LOGIN_EXPIRED ? reopens.expiredOf(line.subtaskId()).orElse(null) : null));
        }
        return new TaskCardView(
            null,
            first.originExecutionId(),
            state,
            AgentLabel.of(labels.get(first.agentId())),
            // 일을 만든 시각이다. 다시 줄 서도 바뀌지 않는다
            first.createdAt(),
            handoffIds,
            approvalIds,
            null,
            resultExecutionId(work, runById, delivery, receivedByAnswer, state),
            state == TaskCardState.RUNNING || state == TaskCardState.NEEDS_ACTION ? latestProgress(work, lineStates, lineProgress, runById) : null,
            first.workId(),
            first.originExecutionId() == null ? first.questionMessageId() : null,
            summarizing,
            delivery == null ? null : new DeliveryRef(delivery.id(), delivery.status().name()),
            lines,
            List.of(),
            null,
            cardAsks,
            work.size() < 2 ? null : first.workTitle(),
            state == TaskCardState.SUCCEEDED && partial(work),
            plan,
            planView == null ? null : planView.conditions(),
            plan != null ? null : movedAt(work),
            null,
            null);
    }


    /**
     * 화면이 카드를 맨 아래로 옮길 기준 시각이다. 그 일의 줄이 실행을 마치고 사람 손(넘기기, 승인, 질문, 상품 고르기)을 기다리며 멈춘 가장 늦은 시각이고, 사람 차례가
     * 끝나도 남는다. 사람 차례가 끝나도 카드가 옮겨 온 자리에 남게 하려는 것이다(docs/features/agent/work-in-view/spec.md 의 DECISION5). 멈춘 적이 없으면 null 이다.
     */
    static Instant movedAt(List<WorkSubtaskView> work) {
        return work.stream().map(WorkSubtaskView::movedAt).filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
    }


    /** 끝난 카드의 「결과 보기」 가 갈 답의 실행 번호다. 결과 답이 아직 전해지지 않았으면 null 이다. */
    private static Long resultExecutionId(
        List<WorkSubtaskView> work, Map<Long, AgentExecution> runById, ResultDelivery delivery, boolean receivedByAnswer, TaskCardState state) {
        if (state != TaskCardState.SUCCEEDED && state != TaskCardState.FAILED) {
            return null;
        }
        if (receivedByAnswer && state == TaskCardState.FAILED) {
            // 실제 결과를 받아 간 줄마다 같은 실행 번호를 적었을 때만 링크한다. 앞서 그만둔 줄의 옛 영수증은 쓰지 않는다.
            List<Long> receivers = work.stream()
                .filter(line -> SubtaskStatus.answerable(line.status(), line.currentExecutionId()))
                .map(line -> runById.get(line.currentExecutionId()))
                .map(run -> run == null ? null : run.resultReceivedByExecutionId())
                .distinct().toList();
            return receivers.size() == 1 ? receivers.getFirst() : null;
        }
        if (receivedByAnswer) {
            // 다음 turn 이 고쳐 받아 간 일은 처음 맡긴 답이 아니라 받아 간 답이 결과다
            return work.stream().map(line -> runById.get(line.currentExecutionId())).filter(Objects::nonNull)
                .map(AgentExecution::resultReceivedByExecutionId).filter(Objects::nonNull).findFirst()
                .orElse(work.getFirst().originExecutionId());
        }
        return delivery != null && delivery.status() == DeliveryStatus.DELIVERED ? delivery.lastAttemptExecutionId() : null;
    }


    /** 끝남인 줄의 보고에 반영하지 않은 칸이 남았는가. 실패, 못 함, 그만둠인 줄의 보고는 세지 않는다(스펙 DECISION49). */
    private static boolean partial(List<WorkSubtaskView> work) {
        return work.stream().anyMatch(line -> line.status() == SubtaskStatus.LOGIN_EXPIRED) || work.stream()
            .filter(line -> line.status() == SubtaskStatus.SUCCEEDED && line.report() != null)
            .anyMatch(line -> line.report().pending());
    }


    /** 결과 답에 낼 줄(끝남과 실행한 뒤의 실패)의 실행이 모두 전했다고 적혔는가. 실행 줄을 읽지 못한 줄이 있으면 거짓이다. */
    private static boolean receivedInTurn(List<WorkSubtaskView> work, Map<Long, AgentExecution> runById) {
        return work.stream()
            .filter(line -> SubtaskStatus.answerable(line.status(), line.currentExecutionId()))
            .map(line -> line.currentExecutionId() == null ? null : runById.get(line.currentExecutionId()))
            .allMatch(run -> run != null && run.resultDeliveredAt() != null);
    }


    /** 진행 중이거나 확인 필요인 줄마다 그 줄의 지금 실행의 마지막 안내, 없으면 마지막으로 시작한 도구다. */
    private Map<Long, TaskCardProgress> progressOf(
        List<WorkSubtaskView> work, Map<Long, SubtaskLineState> lineStates, Map<Long, AgentExecution> runById) {
        Map<Long, AgentExecution> sources = new LinkedHashMap<>();
        for (WorkSubtaskView line : work) {
            SubtaskLineState state = lineStates.get(line.subtaskId());
            AgentExecution current = line.currentExecutionId() == null ? null : runById.get(line.currentExecutionId());
            if (current != null && (state == SubtaskLineState.RUNNING || state == SubtaskLineState.NEEDS_ACTION)) {
                sources.put(line.subtaskId(), current);
            }
        }
        if (sources.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> texts = progress.lines(sources.values());
        Map<Long, String> tools = progress.lastTools(sources.values().stream()
            .map(AgentExecution::id)
            .filter(id -> !texts.containsKey(id))
            .toList());
        Map<String, ConnectorToolName> connectors = toolNames.namesOf(Set.copyOf(tools.values()));
        Map<Long, TaskCardProgress> found = new LinkedHashMap<>();
        sources.forEach((subtaskId, run) -> {
            String text = texts.get(run.id());
            String tool = text == null ? tools.get(run.id()) : null;
            if (text != null || tool != null) {
                found.put(subtaskId, new TaskCardProgress(text, tool, tool == null ? null : connectors.get(tool)));
            }
        });
        return found;
    }


    /** 카드의 한 줄은 가장 늦게 시작한 진행 중 줄의 것이다. */
    private static TaskCardProgress latestProgress(
        List<WorkSubtaskView> work,
        Map<Long, SubtaskLineState> lineStates,
        Map<Long, TaskCardProgress> lineProgress,
        Map<Long, AgentExecution> runById) {
        return work.stream()
            .filter(line -> lineProgress.containsKey(line.subtaskId()))
            .filter(line -> lineStates.get(line.subtaskId()) == SubtaskLineState.RUNNING)
            .max(Comparator.comparing(line -> runById.get(line.currentExecutionId()).startedAt()))
            .map(line -> lineProgress.get(line.subtaskId()))
            .orElse(null);
    }
}
