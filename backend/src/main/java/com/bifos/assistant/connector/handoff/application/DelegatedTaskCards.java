package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.application.dto.AgentLabel;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryRecorder;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardsView;
import com.bifos.assistant.connector.handoff.domain.TaskActionRow;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.handoff.infra.TaskExecutionRepository;
import com.bifos.assistant.orchestration.config.DelegationProperties;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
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
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 대화의 맡긴 일 카드를 실행 줄과 판정 줄에서 만든다. 카드는 저장하지 않는다(spec DECISION11). 상태 모델은
 * {@code docs/features/mobile-default-chat/design.md} 의 「맡긴 일 카드의 상태 모델」 이 갖는다.
 *
 * <p>카드 하나는 맡긴 일 하나다. 기준은 turn 이 바로 맡긴 실행이고, 비서가 플러그인을 바로 불러 멈췄으면 그 turn 의 루트 실행이다.
 * 「다 했어요」 로 닫은 넘기기 뒤에 처음 시작한 turn 은 그 넘기기의 카드에 묶인다(spec DECISION21).
 */
@Service
@RequiredArgsConstructor
public class DelegatedTaskCards {
    private final ConnectorHandoffRepository actions;
    private final TaskExecutionRepository executions;
    private final ResultDeliveryRecorder deliveries;
    private final AgentService agents;
    private final LiveProperties<DelegationProperties> delegation;
    private final Clock clock;


    /** 주인의 대화에 있는 맡긴 일 카드다. 대화가 주인의 것인지는 부르는 쪽이 이미 확인했다. */
    @Transactional(readOnly = true)
    public TaskCardsView cards(CurrentUser user, Long conversationId) {
        List<TaskActionRow> rows = actions.findTaskRows(user.id(), conversationId);
        Map<Long, AgentExecution> known = new HashMap<>();
        executions.findByUserIdAndConversationIdAndDelegationKeyIsNotNullOrderByIdAsc(user.id(), conversationId)
            .forEach(execution -> known.put(execution.id(), execution));
        load(user, conversationId, known, rows.stream().map(TaskActionRow::originExecutionId).toList());
        load(user, conversationId, known, known.values().stream().map(AgentExecution::treeRootId).toList());
        List<AgentExecution> later = rows.stream()
            .filter(row -> row.outcome() == HandoffOutcome.DONE)
            .map(TaskActionRow::closedAt)
            .min(Comparator.naturalOrder())
            .map(since -> executions
                .findByUserIdAndConversationIdAndParentExecutionIdIsNullAndStartedAtGreaterThanEqualOrderByStartedAtAscIdAsc(
                    user.id(), conversationId, since))
            .orElse(List.of());
        later.forEach(execution -> known.put(execution.id(), execution));
        Tasks tasks = new Tasks(known);
        tasks.bind(rows, later);
        return build(conversationId, tasks, rows);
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


    private TaskCardsView build(Long conversationId, Tasks tasks, List<TaskActionRow> rows) {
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
        Map<Long, Long> notices = null;
        List<TaskCardView> cards = new ArrayList<>();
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
            boolean card = its.stream().anyMatch(TaskActionRow::handoff)
                || delegated && (slow || its.stream().anyMatch(TaskActionRow::approval));
            if (!card) {
                if (delegated && anchor.status() == ExecutionStatus.RUNNING) {
                    Instant at = anchor.startedAt().plus(cardAfter);
                    recheckAt = recheckAt == null || at.isBefore(recheckAt) ? at : recheckAt;
                }
                continue;
            }
            TaskCardState state = state(anchor, bound, entry.getValue(), its);
            Long resultMessageId = null;
            Long resultExecutionId = null;
            if (state == TaskCardState.SUCCEEDED) {
                if (!bound.isEmpty()) {
                    resultExecutionId = bound.getLast().id();
                } else if (delegated) {
                    if (notices == null) {
                        notices = noticeOf(conversationId);
                    }
                    resultMessageId = notices.get(anchor.id());
                    resultExecutionId = resultMessageId == null ? anchor.parentExecutionId() : null;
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
                its.stream().filter(row -> row.status() == ActionStatus.PENDING).map(TaskActionRow::publicId).toList(),
                resultMessageId,
                resultExecutionId));
        }
        return new TaskCardsView(cards, recheckAt);
    }


    /**
     * 확인 필요, 진행 중, 끝 상태 순으로 앞선다. 끝 상태는 기준 실행과 묶인 turn 가운데 가장 늦게 시작한 것이 정한다. 그 뒤에 닫은 넘기기가 그만둠이나
     * 이어 갈 수 없음이면 그것이 정한다.
     */
    private static TaskCardState state(
        AgentExecution anchor, List<AgentExecution> bound, List<AgentExecution> members, List<TaskActionRow> its) {
        if (its.stream().anyMatch(row -> row.openHandoff() || row.status() == ActionStatus.PENDING)) {
            return TaskCardState.NEEDS_ACTION;
        }
        if (members.stream().anyMatch(execution -> execution.status() == ExecutionStatus.RUNNING)) {
            return TaskCardState.RUNNING;
        }
        AgentExecution last = bound.isEmpty() ? anchor : bound.getLast();
        TaskActionRow closed = its.stream()
            .filter(row -> row.closedAt() != null)
            .max(Comparator.comparing(TaskActionRow::closedAt))
            .orElse(null);
        if (closed != null && !last.startedAt().isAfter(closed.closedAt())) {
            if (closed.outcome() == HandoffOutcome.STOPPED) {
                return TaskCardState.STOPPED;
            }
            if (closed.outcome() == HandoffOutcome.UNAVAILABLE) {
                return TaskCardState.FAILED;
            }
        }
        return switch (last.status()) {
            case SUCCEEDED -> TaskCardState.SUCCEEDED;
            case FAILED -> TaskCardState.FAILED;
            case CANCELLED -> TaskCardState.STOPPED;
            case RUNNING -> TaskCardState.RUNNING;
        };
    }


    /** 맡긴 실행 번호마다 그 결과를 전한 알림 줄의 메시지 번호다. */
    private Map<Long, Long> noticeOf(Long conversationId) {
        Map<Long, Long> byExecution = new HashMap<>();
        deliveries.delegationResultsByNotice(conversationId)
            .forEach((noticeId, executionIds) -> executionIds.forEach(id -> byExecution.putIfAbsent(id, noticeId)));
        return byExecution;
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
         * 「다 했어요」 로 닫은 넘기기마다, 닫은 뒤 처음 시작한 turn 을 그 넘기기의 카드에 묶는다. 웹은 닫기 답을 받은 뒤 이어 가는 글을 보내므로 그
         * turn 이 이어 간 turn 이다. 닫은 순서대로 묶어, 이어 간 turn 이 다시 넘기기를 내면 같은 카드로 이어진다.
         */
        private void bind(List<TaskActionRow> rows, List<AgentExecution> later) {
            Set<Long> taken = new HashSet<>();
            rows.stream()
                .filter(row -> row.outcome() == HandoffOutcome.DONE && known.containsKey(row.originExecutionId()))
                .sorted(Comparator.comparing(TaskActionRow::closedAt))
                .forEach(row -> {
                    AgentExecution origin = known.get(row.originExecutionId());
                    Long task = keyOf(origin);
                    later.stream()
                        .filter(root -> !root.startedAt().isBefore(row.closedAt()) && root.id() > origin.treeRootId())
                        .filter(root -> root.retryOfExecutionId() == null && !taken.contains(root.id()))
                        .findFirst()
                        .ifPresent(root -> {
                            taken.add(root.id());
                            bound.put(root.id(), task);
                        });
                });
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
