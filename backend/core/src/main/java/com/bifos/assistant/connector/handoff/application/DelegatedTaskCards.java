package com.bifos.assistant.connector.handoff.application;

import org.springframework.beans.factory.ObjectProvider;
import com.bifos.assistant.connector.approval.application.port.PaymentFlowHooks;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.application.dto.AgentLabel;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.application.CardPlaceMessages;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryReads;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryRecorder;
import com.bifos.assistant.chat.delivery.domain.type.DeliveryAttemptStatus;
import com.bifos.assistant.chat.turn.application.port.DelegationSubtaskStates;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.application.dto.DeliveryRef;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineView;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardBundle;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardProgress;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardsView;
import com.bifos.assistant.connector.handoff.application.dto.TaskStopTarget;
import com.bifos.assistant.connector.handoff.application.dto.WorkCardsView;
import com.bifos.assistant.connector.handoff.domain.TaskActionRow;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.handoff.infra.TaskExecutionRepository;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.application.ExecutionProgress;
import com.bifos.assistant.usage.execution.application.dto.ConnectorToolName;
import com.bifos.assistant.usage.execution.application.port.ConnectorToolNames;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 대화의 맡긴 일 카드를 실행 줄과 판정 줄에서 만든다. 카드는 저장하지 않는다(spec DECISION11). 상태 모델은
 * {@code docs/features/chat/mobile-default-chat/design.md} 의 「맡긴 일 카드의 상태 모델」 이 갖는다.
 *
 * <p>카드 하나는 맡긴 일 하나다. 기준은 turn 이 바로 맡긴 실행이고, 비서가 플러그인을 바로 불러 멈췄으면 그 turn 의 루트 실행이다.
 * 「다 했어요」 로 닫은 넘기기 뒤에 처음 시작한 turn 은 그 넘기기의 카드에 묶인다(spec DECISION21).
 */
@Service
@RequiredArgsConstructor
public class DelegatedTaskCards implements DelegationSubtaskStates {
    private final ConnectorHandoffRepository actions;
    private final TaskExecutionRepository executions;
    private final ResultDeliveryRecorder deliveries;
    private final ResultDeliveryReads deliveryReads;
    private final AgentService agents;
    private final ExecutionProgress progress;
    private final ConnectorToolNames toolNames;
    private final LiveProperties<DelegationProperties> delegation;
    private final Clock clock;
    private final WorkTaskCards workCards;
    private final CardPlaceMessages placeMessages;
    private final ObjectProvider<PaymentFlowHooks> paymentHooks;


    @Override
    @Transactional(readOnly = true)
    public Map<Long, State> read(Long userId, Long conversationId, Set<Long> subtaskIds) {
        List<AgentExecution> runs = delegatedRuns(userId, conversationId).stream()
            .filter(run -> run.subtaskId() != null && subtaskIds.contains(run.subtaskId()))
            .toList();
        return workCards.delegationStates(userId, conversationId, subtaskIds, runs, actions.findTaskRows(userId, conversationId));
    }


    /** 주인의 대화에 있는 맡긴 일 카드다. 대화가 주인의 것인지는 부르는 쪽이 이미 확인했다. */
    @Transactional(readOnly = true)
    public TaskCardsView cards(CurrentUser user, Long conversationId) {
        Read read = read(user, conversationId);
        List<TaskCardView> cards = new ArrayList<>(read.built().cards().stream().map(Card::view).toList());
        cards.addAll(read.works().cards());
        cards.replaceAll(card -> placed(conversationId, card));
        List<DeliveryRef> failed = deliveryReads.unattachedRetryable(conversationId).stream()
            .map(state -> new DeliveryRef(state.deliveryId(), state.status().name(),
                placeMessages.lastAt(conversationId, state.updatedAt()).orElse(null)))
            .toList();
        return new TaskCardsView(cards, earlier(read.built().recheckAt(), read.works().recheckAt()), List.of(), failed);
    }


    /** 그 대화의 그 일의 카드다. 일 그만두기의 답이 쓴다. 아직 카드가 아니면 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<TaskCardView> work(CurrentUser user, Long conversationId, Long workId) {
        return read(user, conversationId).works().cards().stream()
            .filter(card -> workId.equals(card.workId()))
            .findFirst()
            .map(card -> placed(conversationId, card));
    }


    /**
     * 카드 하나와 그만두기가 쓸 것이다. 부르는 쪽({@link DelegatedTaskStop})이 트랜잭션을 연다. 그 대화에 그 번호의 카드가 없으면 비어 있다. 일 카드는 고르지 않는다.
     */
    public Optional<TaskStopTarget> task(CurrentUser user, Long conversationId, Long taskId) {
        return read(user, conversationId).built().cards().stream()
            .filter(card -> taskId.equals(card.view().taskId()))
            .findFirst()
            .map(Card::task);
    }


    /**
     * 그 대화의 맡긴 일 카드와 일 카드마다 판정 줄과 묶인 실행이다. 완료한 일({@link FinishedTaskCards})이 카드 안의 쓰기와 승인을 그 카드 줄에 넣으려고 읽는다.
     * 시작하지 않은 계획 카드는 뺀다.
     * 카드와 상태는 {@link #cards} 와 같은 계산이다. 부르는 쪽이 트랜잭션을 연다.
     */
    List<TaskCardBundle> bundles(CurrentUser user, Long conversationId) {
        Read read = read(user, conversationId);
        List<TaskCardBundle> bundles = new ArrayList<>(read.built().cards().stream()
            .map(card -> new TaskCardBundle(card.view(), card.task().rows(), card.members()))
            .toList());
        // 시작하지 않은 계획은 완료한 일과 그만둔 일에 세지 않는다(docs/features/agent/plan-preview/design.md 의 「카드 응답」)
        for (TaskCardView work : read.works().cards().stream().filter(card -> card.state() != TaskCardState.PLAN).toList()) {
            Set<Long> subtasks = work.subtasks().stream().map(SubtaskLineView::subtaskId).collect(Collectors.toSet());
            List<AgentExecution> members = read.runs().stream().filter(run -> subtasks.contains(run.subtaskId())).toList();
            Set<Long> memberIds = members.stream().map(AgentExecution::id).collect(Collectors.toSet());
            bundles.add(new TaskCardBundle(work, read.runRows().stream().filter(row -> memberIds.contains(row.originExecutionId())).toList(),
                members));
        }
        return bundles;
    }


    /**
     * 사람 차례가 있었던 카드에 옮겨 그릴 메시지 번호를 붙인다(docs/features/agent/work-in-view/design.md 의 "옮길 자리 계산"). 질문 아래에 붙는 카드에는 답 번호가 없어
     * 다른 카드와 순서를 견줄 실행 번호도 붙인다(docs/features/chat/chat-flow-only/flow.md 의 "카드의 자리").
     */
    private TaskCardView placed(Long conversationId, TaskCardView card) {
        TaskCardView ordered = card.anchorMessageId() == null ? card
            : card.withOrder(executions.findFirstByConversationIdAndStartedAtLessThanEqualOrderByIdDesc(conversationId, card.startedAt())
                .map(AgentExecution::id).orElse(null));
        if (ordered.movedAt() == null) {
            return ordered;
        }
        return ordered.withMovedAfter(placeMessages.lastAt(conversationId, ordered.movedAt()).orElse(null));
    }


    private record Read(Built built, WorkCardsView works, List<AgentExecution> runs, List<TaskActionRow> runRows) {
    }


    private static Instant earlier(Instant first, Instant second) {
        if (first == null) {
            return second;
        }
        return second == null || first.isBefore(second) ? first : second;
    }


    /**
     * 맡긴 일 카드와 일 카드를 읽는다. 하위 작업 실행({@code subtask_id} 가 있다)과 그 실행이 낸 판정 줄은 맡긴 일 카드에서 빼고 일 카드로 넘긴다. 하위 작업의
     * 넘기기는 글 없이 닫히므로 그 뒤 turn 을 묶지 않는다(docs/features/agent/multi-task-card/design.md 의 「카드 응답」).
     */
    private Read read(CurrentUser user, Long conversationId) {
        Map<Long, AgentExecution> known = new HashMap<>();
        List<AgentExecution> runs = new ArrayList<>();
        delegatedRuns(user.id(), conversationId)
            .forEach(execution -> {
                if (execution.subtaskId() == null) {
                    known.put(execution.id(), execution);
                } else {
                    runs.add(execution);
                }
            });
        Set<Long> runIds = runs.stream().map(AgentExecution::id).collect(Collectors.toSet());
        List<TaskActionRow> rows = new ArrayList<>();
        List<TaskActionRow> runRows = new ArrayList<>();
        actions.findTaskRows(user.id(), conversationId).forEach(row -> (runIds.contains(row.originExecutionId()) ? runRows : rows).add(row));
        WorkCardsView works = workCards.build(user.id(), conversationId, runs, runRows, clock.instant(), delegation.current().cardAfter());
        return new Read(readTasks(user, conversationId, known, rows), works, runs, runRows);
    }


    private List<AgentExecution> delegatedRuns(Long userId, Long conversationId) {
        return executions.findByUserIdAndConversationIdAndDelegationKeyIsNotNullOrderByIdAsc(userId, conversationId);
    }


    private Built readTasks(CurrentUser user, Long conversationId, Map<Long, AgentExecution> known, List<TaskActionRow> rows) {
        load(user, conversationId, known, rows.stream().map(TaskActionRow::originExecutionId).toList());
        load(user, conversationId, known, known.values().stream().map(AgentExecution::treeRootId).toList());
        List<AgentExecution> later = rows.stream()
            .filter(row -> HandoffOutcome.continues(row.outcome()))
            .map(TaskActionRow::closedAt)
            .min(Comparator.naturalOrder())
            .map(since -> executions
                .findByUserIdAndConversationIdAndParentExecutionIdIsNullAndStartedAtGreaterThanEqualOrderByStartedAtAscIdAsc(
                    user.id(), conversationId, since))
            .orElse(List.of());
        later.forEach(execution -> known.put(execution.id(), execution));
        Map<TaskActionRow, Long> causes = causes(user, conversationId, rows);
        load(user, conversationId, known, List.copyOf(causes.values()));
        load(user, conversationId, known,
            causes.values().stream().map(known::get).filter(Objects::nonNull).map(AgentExecution::treeRootId).toList());
        Tasks tasks = new Tasks(known);
        tasks.bind(rows, later, causes);
        return build(conversationId, tasks, rows);
    }


    private record Card(TaskCardView view, TaskStopTarget task, List<AgentExecution> members) {
    }

    private record Built(List<Card> cards, Instant recheckAt) {
    }


    /**
     * 같은 플러그인의 다른 호출이 닫은 넘기기마다, 넘기기 뒤 닫기 전까지 처음 판정된 같은 플러그인 호출의 실행 번호다. 사람이 단추 대신 입력창으로 답해
     * 이어 간 turn 을 찾는다(spec DECISION13, DECISION23).
     */
    private Map<TaskActionRow, Long> causes(CurrentUser user, Long conversationId, List<TaskActionRow> rows) {
        Map<TaskActionRow, Long> causes = new HashMap<>();
        rows.stream()
            .filter(row -> row.closedByCall() && row.handoffAt() != null)
            .forEach(row -> actions.findCallOrigins(user.id(), conversationId, row.connectorId(), row.handoffAt(), row.closedAt())
                .stream()
                .filter(origin -> !origin.equals(row.originExecutionId()))
                .findFirst()
                .ifPresent(origin -> causes.put(row, origin)));
        return causes;
    }


    private void load(CurrentUser user, Long conversationId, Map<Long, AgentExecution> known, List<Long> ids) {
        List<Long> missing = ids.stream().filter(Objects::nonNull).filter(id -> !known.containsKey(id)).distinct().toList();
        if (missing.isEmpty()) {
            return;
        }
        executions.findAllByIdIn(missing).stream()
            .filter(execution -> user.id().equals(execution.userId()) && conversationId.equals(execution.conversationId()))
            .forEach(execution -> known.put(execution.id(), execution));
    }


    private Built build(Long conversationId, Tasks tasks, List<TaskActionRow> rows) {
        Instant now = clock.instant();
        Duration cardAfter = delegation.current().cardAfter();
        Map<Long, List<TaskActionRow>> rowsByTask = new HashMap<>();
        rows.stream()
            .filter(row -> tasks.known.containsKey(row.originExecutionId()))
            .forEach(row -> rowsByTask.computeIfAbsent(tasks.keyOf(tasks.known.get(row.originExecutionId())),
                key -> new ArrayList<>()).add(row));
        Map<Long, List<AgentExecution>> members = tasks.known.values().stream()
            .collect(Collectors.groupingBy(tasks::keyOf, TreeMap::new, Collectors.toList()));
        Map<Long, Agent> labels = agents.byIds(tasks.known.values().stream().map(AgentExecution::agentId).toList());
        ResultPlaces places = null;
        List<TaskCardView> cards = new ArrayList<>();
        List<TaskStopTarget> found = new ArrayList<>();
        List<List<AgentExecution>> memberLists = new ArrayList<>();
        Map<Integer, AgentExecution> lineSources = new HashMap<>();
        Instant recheckAt = null;
        for (var entry : members.entrySet()) {
            AgentExecution anchor = tasks.known.get(entry.getKey());
            if (anchor == null) {
                continue;
            }
            List<TaskActionRow> its = rowsByTask.getOrDefault(anchor.id(), List.of());
            List<AgentExecution> bound = tasks.boundTo(anchor.id());
            boolean delegated = anchor.parentExecutionId() != null;
            boolean slow = delegated && !Duration.between(anchor.startedAt(), Objects.requireNonNullElse(anchor.finishedAt(), now))
                .minus(cardAfter).isNegative();
            boolean card = its.stream().anyMatch(TaskActionRow::handoff) || !bound.isEmpty()
                || delegated && (slow || its.stream().anyMatch(TaskActionRow::approval));
            if (!card) {
                if (delegated && anchor.status() == ExecutionStatus.RUNNING) {
                    Instant at = anchor.startedAt().plus(cardAfter);
                    recheckAt = recheckAt == null || at.isBefore(recheckAt) ? at : recheckAt;
                }
                continue;
            }
            TaskCardState state = TaskCardStates.withPayment(TaskCardStates.of(anchor, bound, entry.getValue(), its), its, paymentHooks);
            Long resultMessageId = null;
            Long resultExecutionId = null;
            if (state == TaskCardState.SUCCEEDED) {
                if (!bound.isEmpty()) {
                    resultExecutionId = bound.getLast().id();
                } else if (delegated) {
                    if (places == null) {
                        places = resultPlaces(conversationId);
                    }
                    resultMessageId = places.notices().get(anchor.id());
                    resultExecutionId = resultMessageId == null
                        ? places.answers().getOrDefault(anchor.id(), anchor.parentExecutionId())
                        : null;
                } else {
                    resultExecutionId = anchor.id();
                }
            }
            cards.add(new TaskCardView(
                anchor.id(),
                delegated ? anchor.parentExecutionId() : anchor.id(),
                state,
                AgentLabel.of(labels.get(anchor.agentId())),
                anchor.startedAt(),
                its.stream().filter(TaskActionRow::openHandoff).map(TaskActionRow::publicId).toList(),
                its.stream()
                    .filter(row -> row.shownApproval() || state == TaskCardState.STOPPED && row.status() == ActionStatus.REJECTED)
                    .map(TaskActionRow::publicId)
                    .toList(),
                resultMessageId,
                resultExecutionId,
                // 일 카드가 아닌 맡긴 일 카드도 스펙의 일 카드라 옮긴다. 멈춤 기록이 없어 단계가 있는 넘기기를 띄운 가장 늦은 시각을 쓴다. 배포 전 넘기기도
                // 그 시각에 마지막이던 메시지로 자리를 정하므로, 맡긴 답 안에서 띄운 넘기기는 옮기지 않고 그 뒤에 띄운 넘기기만 그 자리로 옮긴다
                null).withMovedAt(its.stream().map(TaskActionRow::humanAt).filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null)));
            List<Long> stopDelegations = new ArrayList<>(delegated ? List.of(anchor.id()) : List.of());
            List<Long> stopTurns = new ArrayList<>();
            for (AgentExecution root : bound) {
                entry.getValue().stream()
                    .filter(execution -> root.id().equals(execution.parentExecutionId()) && execution.delegationKey() != null)
                    .forEach(execution -> stopDelegations.add(execution.id()));
                if (root.status() == ExecutionStatus.RUNNING) {
                    stopTurns.add(root.id());
                }
            }
            Set<Long> tops = Set.copyOf(stopDelegations);
            boolean running = !stopTurns.isEmpty() || entry.getValue().stream()
                .anyMatch(execution -> execution.status() == ExecutionStatus.RUNNING && tasks.under(execution, tops));
            found.add(new TaskStopTarget(null, its, stopDelegations, stopTurns, running));
            memberLists.add(entry.getValue());
            if (state == TaskCardState.RUNNING || state == TaskCardState.NEEDS_ACTION) {
                lineSources.put(cards.size() - 1, bound.isEmpty() ? anchor : bound.getLast());
            }
        }
        List<TaskCardView> views = withTitles(withProgress(cards, lineSources), tasks.known);
        List<Card> built = new ArrayList<>();
        for (int i = 0; i < views.size(); i++) {
            TaskStopTarget task = found.get(i);
            // 화면이 맡은 에이전트 캐릭터의 모습을 고르려고 그 맡긴 실행들의 도구 사건을 본다(agent-avatar 설계 DECISION11).
            TaskCardView view = views.get(i).withDelegations(task.delegations());
            built.add(new Card(view, new TaskStopTarget(view, task.rows(), task.delegations(), task.turns(), task.running()),
                memberLists.get(i)));
        }
        return new Built(built, recheckAt);
    }


    /**
     * 카드마다 맡길 때 받은 작업 이름을 붙인다. 이름은 카드의 기준 실행 줄에 적혀 있고, 이어 간 turn 은 새 줄을 만들지 않으므로 기준 실행만 읽는다.
     * 이름이 없으면 카드는 그대로다.
     */
    private List<TaskCardView> withTitles(List<TaskCardView> cards, Map<Long, AgentExecution> known) {
        List<AgentExecution> cardAnchors = cards.stream()
            .map(card -> known.get(card.taskId()))
            .filter(Objects::nonNull)
            .toList();
        Map<Long, String> titles = progress.titles(cardAnchors);
        if (titles.isEmpty()) {
            return cards;
        }
        return cards.stream()
            .map(card -> titles.containsKey(card.taskId()) ? card.withTitle(titles.get(card.taskId())) : card)
            .toList();
    }


    /**
     * 진행 중이거나 확인 필요인 카드에 한 줄을 붙인다. 한 줄의 출처는 상태를 정하는 실행(기준 실행, 이어 간 turn 이 있으면 가장 늦게 시작한
     * 것)이다. 그 실행의 마지막 중간 안내가 있으면 그 글, 없으면 마지막으로 시작한 도구의 이름이다(spec DECISION4).
     *
     * @param sources 카드 목록의 자리마다 한 줄을 읽을 실행
     */
    private List<TaskCardView> withProgress(List<TaskCardView> cards, Map<Integer, AgentExecution> sources) {
        if (sources.isEmpty()) {
            return cards;
        }
        Map<Long, String> lines = progress.lines(sources.values());
        Map<Long, String> tools = progress.lastTools(sources.values().stream()
            .map(AgentExecution::id)
            .filter(id -> !lines.containsKey(id))
            .toList());
        Map<String, ConnectorToolName> connectors = toolNames.namesOf(Set.copyOf(tools.values()));
        List<TaskCardView> withLines = new ArrayList<>(cards);
        sources.forEach((index, source) -> {
            String text = lines.get(source.id());
            String tool = text == null ? tools.get(source.id()) : null;
            if (text == null && tool == null) {
                return;
            }
            withLines.set(index, cards.get(index).withProgress(new TaskCardProgress(text, tool, tool == null ? null : connectors.get(tool))));
        });
        return withLines;
    }


    /**
     * 끝난 맡긴 일 카드의 "결과 보기" 가 갈 곳이다. 옛 위임 결과 알림 줄로 전한 결과는 그 줄의 메시지 번호, 알림 줄 없이 결과 답으로 전한 결과는 그 답이
     * 남은 마지막 시도의 실행 번호다. 둘 다 없으면 맡긴 답으로 간다.
     */
    private ResultPlaces resultPlaces(Long conversationId) {
        Map<Long, Long> notices = new HashMap<>();
        deliveries.delegationResultsByNotice(conversationId)
            .forEach((noticeId, executionIds) -> executionIds.forEach(id -> notices.putIfAbsent(id, noticeId)));
        Map<Long, Long> answers = new HashMap<>();
        deliveries.delegationTurns(conversationId).forEach((executionId, turn) -> {
            if (turn.status() == DeliveryAttemptStatus.SUCCEEDED) {
                answers.put(executionId, turn.executionId());
            }
        });
        return new ResultPlaces(notices, answers);
    }


    private record ResultPlaces(Map<Long, Long> notices, Map<Long, Long> answers) {
    }

    /** 읽은 실행 줄과, 「다 했어요」 로 이어 간 turn 이 묶인 카드다. */
    private static final class Tasks {
        private final Map<Long, AgentExecution> known;
        /** 이어 간 turn 의 루트 실행 번호마다 그 turn 이 묶인 카드의 기준 실행 번호다. */
        private final Map<Long, Long> bound = new LinkedHashMap<>();


        private Tasks(Map<Long, AgentExecution> known) {
            this.known = known;
        }


        /**
         * 닫은 넘기기마다 그 뒤를 이어 간 turn 을 그 넘기기의 카드에 묶는다. 닫은 순서대로 묶어, 이어 간 turn 이 다시 넘기기를 내면 같은 카드로
         * 이어진다.
         *
         * <p>「다 했어요」 로 닫았으면 닫은 뒤 처음 시작한 turn 이다. 웹은 닫기 답을 받은 뒤 이어 가는 글을 보내므로 그 turn 이 이어 간 turn 이다.
         * 같은 플러그인의 다른 호출이 닫았으면(입력창으로 답한 경우) 그 호출의 turn 이다. 같은 turn 안의 호출이면 묶을 것이 없다.
         */
        private void bind(List<TaskActionRow> rows, List<AgentExecution> later, Map<TaskActionRow, Long> causes) {
            Set<Long> taken = new HashSet<>();
            rows.stream()
                .filter(row -> (HandoffOutcome.continues(row.outcome()) || causes.containsKey(row))
                    && known.containsKey(row.originExecutionId()))
                .sorted(Comparator.comparing(TaskActionRow::closedAt))
                .forEach(row -> {
                    AgentExecution origin = known.get(row.originExecutionId());
                    Long task = keyOf(origin);
                    AgentExecution cause = causes.containsKey(row) ? known.get(causes.get(row)) : null;
                    List<AgentExecution> candidates = HandoffOutcome.continues(row.outcome()) ? later.stream()
                        .filter(root -> !root.startedAt().isBefore(row.closedAt()) && root.retryOfExecutionId() == null)
                        .toList()
                        : cause == null ? List.of() : Stream.ofNullable(known.get(cause.treeRootId())).toList();
                    candidates.stream()
                        .filter(root -> root.id() > origin.treeRootId() && !taken.contains(root.id()) && boundKey(root) == null)
                        .findFirst()
                        .ifPresent(root -> {
                            taken.add(root.id());
                            bound.put(root.id(), task);
                        });
                });
        }


        /** 그 실행이 {@code tops} 가운데 하나이거나 그 아래인가. 부모 사슬을 따라 올라간다. */
        private boolean under(AgentExecution execution, Set<Long> tops) {
            AgentExecution current = execution;
            for (int guard = 0; current != null && guard < 16; guard++) {
                if (tops.contains(current.id())) {
                    return true;
                }
                current = current.parentExecutionId() == null ? null : known.get(current.parentExecutionId());
            }
            return false;
        }


        /** 묶인 turn 의 루트 실행이다. 시작 순이다. 재시도한 루트도 같은 카드에 든다. */
        private List<AgentExecution> boundTo(Long task) {
            return known.values().stream()
                .filter(execution -> execution.parentExecutionId() == null && !execution.id().equals(task))
                .filter(execution -> task.equals(boundKey(execution)))
                .sorted(Comparator.comparing(AgentExecution::startedAt).thenComparing(AgentExecution::id))
                .toList();
        }


        /** 그 루트가 묶인 카드다. 재시도한 루트는 처음 루트를 따른다. 묶이지 않았으면 null 이다. */
        private Long boundKey(AgentExecution root) {
            AgentExecution current = root;
            for (int guard = 0; current != null && guard < 16; guard++) {
                Long task = bound.get(current.id());
                if (task != null) {
                    return task;
                }
                current = current.retryOfExecutionId() == null ? null : known.get(current.retryOfExecutionId());
            }
            return null;
        }


        /**
         * 실행이 속한 카드의 기준 실행 번호다. 이어 간 turn 이면 묶인 카드, turn 이 바로 맡긴 실행의 아래면 그 맡긴 실행, 아니면 turn 의 루트다.
         */
        private Long keyOf(AgentExecution execution) {
            Long root = execution.treeRootId();
            AgentExecution rootExecution = known.get(root);
            Long task = rootExecution == null ? null : boundKey(rootExecution);
            if (task != null) {
                return task;
            }
            AgentExecution current = execution;
            for (int guard = 0; current.parentExecutionId() != null && !current.parentExecutionId().equals(root) && guard < 16; guard++) {
                AgentExecution parent = known.get(current.parentExecutionId());
                if (parent == null) {
                    return root;
                }
                current = parent;
            }
            return current.parentExecutionId() != null && current.delegationKey() != null ? current.id() : root;
        }
    }
}
