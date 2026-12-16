package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.application.dto.AgentLabel;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryRecorder;
import com.bifos.assistant.chat.delivery.application.dto.DelegationTurn;
import com.bifos.assistant.chat.delivery.domain.type.DeliveryAttemptStatus;
import com.bifos.assistant.chat.turn.application.dto.DelegationLine;
import com.bifos.assistant.chat.turn.application.dto.DelegationLineStatus;
import com.bifos.assistant.chat.turn.application.port.DelegationSubtaskStates;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 대화 안에 보이는 맡긴 줄과 결과 도착 줄을 읽는다(docs/features/agent/agent-team/design.md 의 「PR2 협업 보이기」).
 *
 * <p>맡긴 줄로 보일 위임은 대화의 turn(루트 실행)이 바로 맡긴 실행이다. 맡은 에이전트가 다시 맡긴 손자는 실행 트리에서 본다.
 * 대화 하나를 열 때 질의가 답 수만큼 늘지 않게 목록으로 한 번에 읽는다.
 */
@Component
@RequiredArgsConstructor
public class DelegationLines {
    private final AgentExecutionRepository executions;
    private final ResultDeliveryRecorder deliveries;
    private final AgentService agents;
    private final ChatMessageRepository messages;
    private final DelegationSubtaskStates subtaskStates;


    /**
     * 답 줄의 실행 번호마다 그 실행이 바로 맡긴 위임이다. 실행 번호순이다. 맡긴 것이 없는 답은 빠진다.
     */
    public Map<Long, List<DelegationLine>> byAnswer(List<ChatMessage> history) {
        List<Long> answerExecutions = history.stream()
            .filter(message -> message.role() == MessageRole.ASSISTANT)
            .map(ChatMessage::executionId)
            .filter(Objects::nonNull)
            .distinct()
            .toList();
        if (answerExecutions.isEmpty()) {
            return Map.of();
        }
        List<AgentExecution> children = executions
            .findByParentExecutionIdInAndDelegationKeyIsNotNullOrderByIdAsc(answerExecutions);
        Map<Long, Agent> labels = agentsOf(children);
        Map<Long, DelegationSubtaskStates.State> states = statesOf(children);
        // 하위 작업이 멈췄다 다시 돌아도 첫 실행 자리에 한 줄만 두고, 지금 하위 작업 상태를 보여 준다.
        Map<String, AgentExecution> firsts = new LinkedHashMap<>();
        Map<String, AgentExecution> lasts = new HashMap<>();
        for (AgentExecution child : children) {
            String key = runKey(child);
            firsts.putIfAbsent(key, child);
            lasts.put(key, child);
        }
        Map<Long, List<DelegationLine>> lines = new LinkedHashMap<>();
        firsts.forEach((key, first) -> lines.computeIfAbsent(first.parentExecutionId(), parent -> new ArrayList<>())
            .add(lineOf(first.id(), lasts.get(key), labels, states)));
        return lines;
    }


    /** 같은 답이 맡긴 같은 하위 작업의 실행이면 같은 열쇠다. 하위 작업이 아닌 위임은 실행마다 다르다. */
    private static String runKey(AgentExecution child) {
        return child.subtaskId() == null ? "run:" + child.id() : "subtask:" + child.parentExecutionId() + ":" + child.subtaskId();
    }


    /**
     * 위임 결과 알림 줄의 메시지 번호마다 그 줄이 전한 결과다. 묶음의 항목 순서다.
     *
     * <p>그 사용자와 그 대화의 실행만 싣는다. 지워졌거나 남의 실행 번호는 뺀다.
     *
     * @param conversationId 주인인 것을 이미 확인한 대화의 번호
     */
    public Map<Long, List<DelegationLine>> byResultNotice(CurrentUser user, Long conversationId, List<Long> noticeIds) {
        Map<Long, List<Long>> byNotice = deliveries.delegationResultsByNotice(conversationId, noticeIds);
        if (byNotice.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = byNotice.values().stream().flatMap(Collection::stream).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, AgentExecution> found = executions.findAllById(ids).stream()
            .filter(execution -> user.id().equals(execution.userId())
                && conversationId.equals(execution.conversationId()))
            .collect(Collectors.toMap(AgentExecution::id, Function.identity()));
        Map<Long, Agent> labels = agentsOf(found.values());
        Map<Long, List<DelegationLine>> lines = new HashMap<>();
        byNotice.forEach((noticeId, executionIds) -> {
            List<DelegationLine> results = executionIds.stream()
                .map(found::get)
                .filter(Objects::nonNull)
                .map(execution -> lineOf(execution, labels))
                .toList();
            if (!results.isEmpty()) {
                lines.put(noticeId, results);
            }
        });
        return lines;
    }


    /** 기억을 남긴 실행마다 카드를 그릴 답의 실행 번호를 찾는다. 주인 확인은 부르는 쪽이 마친다. */
    @Transactional(readOnly = true)
    public Map<Long, Long> answerExecutionIds(CurrentUser user, Long conversationId, Collection<Long> executionIds) {
        if (executionIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, DelegationTurn> deliveryTurns = deliveries.delegationTurns(conversationId);
        Map<Long, AgentExecution> found = new HashMap<>();
        Set<Long> visited = new HashSet<>();
        List<Long> batch = executionIds.stream().distinct().toList();
        while (!batch.isEmpty()) {
            visited.addAll(batch);
            List<AgentExecution> owned = executions.findAllById(batch).stream()
                .filter(execution -> user.id().equals(execution.userId())
                    && conversationId.equals(execution.conversationId()))
                .toList();
            owned.forEach(execution -> found.put(execution.id(), execution));
            batch = owned.stream().map(AgentExecution::resultReceivedByExecutionId)
                .filter(Objects::nonNull)
                .filter(id -> !visited.contains(id))
                .distinct()
                .toList();
        }
        Set<Long> savedAnswers = Set.copyOf(messages.findAssistantExecutionIds(conversationId));
        Map<Long, Long> answers = new HashMap<>();
        for (Long id : executionIds) {
            Long answer = answerOf(id, found, deliveryTurns, savedAnswers);
            if (answer != null) {
                answers.put(id, answer);
            }
        }
        return answers;
    }


    private static Long answerOf(
        Long id, Map<Long, AgentExecution> found, Map<Long, DelegationTurn> deliveryTurns,
        Set<Long> savedAnswers) {
        Set<Long> path = new HashSet<>();
        Long answer = null;
        for (Long current = id; current != null && path.add(current);) {
            AgentExecution execution = found.get(current);
            if (execution == null) {
                break;
            }
            DelegationTurn delivery = deliveryTurns.get(current);
            if (delivery != null && delivery.status() == DeliveryAttemptStatus.SUCCEEDED) {
                return delivery.executionId();
            }
            // 도구로 받은 쪽에서 답을 찾을 수 있으면 진행 중인 전달보다 앞선다.
            if (delivery != null && delivery.status() == DeliveryAttemptStatus.RUNNING) {
                answer = delivery.executionId();
            } else if (savedAnswers.contains(current) || (execution.parentExecutionId() == null
                && execution.delegationKey() == null
                && (current.equals(id) || execution.status() == ExecutionStatus.RUNNING))) {
                answer = current;
            }
            current = execution.resultReceivedByExecutionId();
        }
        return answer;
    }


    /**
     * 실행 하나의 맡긴 줄이다. 대화의 turn 이 바로 맡긴 위임이 아니면(위임이 아닌 실행, 손자 위임, 대화가 없는 실행) 비어 있다.
     */
    public Optional<DelegationLine> directDelegation(Long executionId) {
        return executions.findById(executionId)
            .filter(DelegationLines::isDirectDelegation)
            .map(execution -> {
                Long lineId = firstRunOf(execution);
                Long statusExecutionId = execution.subtaskId() == null ? null : execution.id();
                return new DelegationLine(lineId, execution.parentExecutionId(), DelegationLineStatus.of(execution.status()),
                    AgentLabel.of(agentsOf(List.of(execution)).get(execution.agentId())), statusExecutionId);
            });
    }


    /** 하위 작업에 속하지 않은 위임은 실행이 끝나면 상태를 바로 읽는다. */
    public Optional<DelegationLine> finishedStandaloneDelegation(Long executionId) {
        return executions.findById(executionId)
            .filter(execution -> execution.subtaskId() == null && isDirectDelegation(execution))
            .map(execution -> lineOf(execution, agentsOf(List.of(execution))));
    }


    /** 손자 실행이 마지막으로 끝나 하위 작업이 옮겨졌으면 그 하위 작업의 맡긴 줄도 다시 읽는다. */
    public Optional<DelegationLine> settledSubtaskDelegation(Long executionId) {
        return executions.findById(executionId).filter(execution -> execution.subtaskId() != null).flatMap(execution -> {
            if (isDirectDelegation(execution)) {
                return Optional.of(delegationOf(firstRunOf(execution), execution));
            }
            if (execution.rootExecutionId() == null) {
                return Optional.empty();
            }
            return executions.findFirstBySubtaskIdAndParentExecutionIdAndDelegationKeyIsNotNullOrderByIdAsc(
                execution.subtaskId(), execution.rootExecutionId())
                .filter(DelegationLines::isDirectDelegation)
                .map(first -> delegationOf(first.id(), first));
        });
    }


    private DelegationLine delegationOf(Long lineId, AgentExecution execution) {
        return lineOf(lineId, execution, agentsOf(List.of(execution)), statesOf(List.of(execution)));
    }


    /**
     * 그 줄의 번호다. 하위 작업의 다시 실행은 같은 답이 맡긴 그 하위 작업의 첫 실행 번호를 써서, 화면이 사건으로 받은 줄을 새 줄로 늘리지 않고 같은 줄로 받게
     * 한다(docs/features/agent/multi-task-card/design.md 의 「다시 돈 하위 작업의 맡긴 줄」).
     */
    private Long firstRunOf(AgentExecution execution) {
        if (execution.subtaskId() == null) {
            return execution.id();
        }
        return executions.findFirstBySubtaskIdAndParentExecutionIdAndDelegationKeyIsNotNullOrderByIdAsc(
            execution.subtaskId(), execution.parentExecutionId()).map(AgentExecution::id).orElse(execution.id());
    }


    /** 위임 실행이고 부모가 그 트리의 루트다. 곧 사용자 대화의 turn 이 바로 맡겼다. */
    static boolean isDirectDelegation(AgentExecution execution) {
        return execution.delegationKey() != null
            && execution.conversationId() != null
            && execution.parentExecutionId() != null
            && execution.parentExecutionId().equals(execution.rootExecutionId());
    }


    /** 에이전트 번호가 null 인 실행도 {@code get} 으로 찾으므로, null 키를 받는 {@link AgentService#byIds} 의 맵을 쓴다. */
    private Map<Long, Agent> agentsOf(Collection<AgentExecution> found) {
        return agents.byIds(found.stream().map(AgentExecution::agentId).toList());
    }


    private static DelegationLine lineOf(AgentExecution execution, Map<Long, Agent> labels) {
        return new DelegationLine(execution.id(), execution.parentExecutionId(), execution.status(), AgentLabel.of(labels.get(execution.agentId())));
    }


    /** 하위 작업의 상태는 대화마다 한 번에 읽는다. */
    private Map<Long, DelegationSubtaskStates.State> statesOf(List<AgentExecution> children) {
        Map<Long, List<AgentExecution>> byConversation = children.stream()
            .filter(child -> child.subtaskId() != null && child.conversationId() != null)
            .collect(Collectors.groupingBy(AgentExecution::conversationId));
        Map<Long, DelegationSubtaskStates.State> states = new HashMap<>();
        byConversation.forEach((conversationId, runs) -> states.putAll(subtaskStates.read(runs.getFirst().userId(), conversationId,
            runs.stream().map(AgentExecution::subtaskId).collect(Collectors.toSet()))));
        return states;
    }


    private static DelegationLine lineOf(Long lineId, AgentExecution execution, Map<Long, Agent> labels,
        Map<Long, DelegationSubtaskStates.State> states) {
        AgentLabel label = AgentLabel.of(labels.get(execution.agentId()));
        DelegationSubtaskStates.State state = execution.subtaskId() == null ? null : states.get(execution.subtaskId());
        if (state == null) {
            return new DelegationLine(lineId, execution.parentExecutionId(), execution.status(), label);
        }
        Long statusExecutionId = state.executionId() == null ? execution.id() : state.executionId();
        return new DelegationLine(lineId, execution.parentExecutionId(), state.status(), label, statusExecutionId);
    }
}
