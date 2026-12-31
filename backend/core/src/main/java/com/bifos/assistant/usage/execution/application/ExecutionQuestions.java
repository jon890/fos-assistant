package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.usage.execution.infra.repository.ExecutionQuestionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사람이 보낸 turn 의 실행과 그 질문 메시지를 잇는다(ADR-20261204 / memory-auto-save).
 *
 * <p>잇는 값은 실행 줄의 {@code question_message_id} 하나다. 질문 메시지의 내용과 보낸 사람은 대화 쪽이 읽는다.
 */
@Service
@RequiredArgsConstructor
public class ExecutionQuestions {
    private final ExecutionQuestionRepository questions;
    private final AgentExecutionRepository executions;
    private final ExecutionEventRepository events;
    private final Clock clock;


    /**
     * 그 실행에 질문 메시지를 잇는다. 이미 이어 두었으면 바꾸지 않는다.
     *
     * @return 이번에 이었으면 참
     */
    @Transactional
    public boolean link(Long executionId, Long messageId) {
        return questions.link(executionId, messageId) == 1;
    }


    /** 질문이 없는 실행에 그 실행이 이어 가는 앞 실행을 적는다. */
    @Transactional
    public void continueFrom(Long executionId, Long originExecutionId) {
        if (executions.lockById(executionId).isPresent()) {
            events.save(ExecutionEvent.continuedFrom(executionId, events.firstNegativeSequence(executionId) - 1, originExecutionId, clock.instant()));
        }
    }


    /** 카드에서 그만둔 일의 마무리 답을 쓰는 실행에 그 카드를 띄운 실행을 적는다. */
    @Transactional
    public void stopFrom(Long executionId, Long originExecutionId) {
        if (executions.lockById(executionId).isPresent()) {
            events.save(ExecutionEvent.stoppedFrom(executionId, events.firstNegativeSequence(executionId) - 1, originExecutionId, clock.instant()));
        }
    }


    /** 앞 turn 에서 넘어와 이 실행을 함께 연 말풍선을 적는다. */
    @Transactional
    public void carry(Long executionId, List<Long> messageIds) {
        if (messageIds.isEmpty() || executions.lockById(executionId).isEmpty()) {
            return;
        }
        int sequence = events.firstNegativeSequence(executionId);
        for (Long messageId : messageIds) {
            sequence--;
            events.save(ExecutionEvent.carriedMessage(executionId, sequence, messageId, clock.instant()));
        }
    }


    /** 그 실행들을 함께 연 넘어온 말풍선의 메시지 번호다. */
    @Transactional(readOnly = true)
    public List<Long> carriedInto(List<Long> executionIds) {
        return messagesIn(executionIds, ExecutionEventType.CARRIED_MESSAGE);
    }


    /** 그 실행이 도는 동안 답은 두고 맡긴 일 하나만 그만둔 말풍선을 적는다. */
    @Transactional
    public void stoppedWork(Long executionId, Long messageId) {
        if (executions.lockById(executionId).isPresent()) {
            events.save(ExecutionEvent.workStopped(executionId, events.firstNegativeSequence(executionId) - 1, messageId, clock.instant()));
        }
    }


    /** 그 실행들이 도는 동안 답은 두고 맡긴 일 하나만 그만둔 말풍선의 메시지 번호다. 실행 번호가 비어 있으면 부르지 않는다. */
    @Transactional(readOnly = true)
    public List<Long> workStopsDuring(List<Long> executionIds) {
        return messagesIn(executionIds, ExecutionEventType.WORK_STOPPED);
    }


    /** 그 실행이 연결 준비를 기다리던 일을 안내받았다고 적는다. */
    @Transactional
    public void toldWaiting(Long executionId) {
        if (executions.lockById(executionId).isPresent()) {
            events.save(ExecutionEvent.waitingTold(executionId, events.firstNegativeSequence(executionId) - 1, clock.instant()));
        }
    }


    /** 연결 준비를 기다리던 일을 안내받은 실행인가. */
    @Transactional(readOnly = true)
    public boolean wasToldWaiting(Long executionId) {
        return !events.findByExecutionIdInAndEventTypeOrderByExecutionIdAscSequenceAsc(List.of(executionId), ExecutionEventType.WAITING_TOLD).isEmpty();
    }


    /** 그 대화에서 그 질문에 답한 실행들이다. 다시 시도와 로그인을 마친 뒤 이어 간 실행이 원래 실행과 함께 든다. */
    @Transactional(readOnly = true)
    public List<Long> runsOf(Long conversationId, Long messageId) {
        return questions.findIdsByQuestion(conversationId, messageId);
    }


    /** 질문 없이 앞 실행을 이어 열었거나 그만둔 일의 마무리 답을 쓰는 실행이면 그 앞 실행의 번호다. 둘은 {@link #stopped} 로 가른다. */
    @Transactional(readOnly = true)
    public Optional<Long> continuedFrom(Long executionId) {
        return originIn(executionId, ExecutionEventType.CONTINUED_FROM).or(() -> originIn(executionId, ExecutionEventType.STOPPED_FROM));
    }


    /**
     * 질문 없이 로그인 뒤 이어 간 루트들의 처음 질문이다. 한 층의 실행과 사건을 묶어 읽는다. 같은 사용자의 같은 대화에서 과거의 한 실행만 잇고,
     * 그만둔 글, 어긋난 번호, 여러 앞 실행, 오래 이어진 사슬은 질문으로 묶지 않는다.
     */
    @Transactional(readOnly = true)
    public Map<Long, Long> continuedQuestionIds(Long userId, Collection<Long> rootIds) {
        Map<Long, AgentExecution> active = new HashMap<>(runs(rootIds));
        active.values().removeIf(run -> !Objects.equals(userId, run.userId()) || run.conversationId() == null
            || !run.id().equals(run.treeRootId()) || run.questionMessageId() != null);
        Map<Long, Long> found = new HashMap<>();
        // 같은 층의 앞 실행은 모두 한 번에 읽고, 길어진 사슬은 별개의 요청으로 둔다.
        for (int depth = 0; !active.isEmpty() && depth < 16; depth++) {
            Set<Long> ids = active.values().stream().map(AgentExecution::id).collect(Collectors.toSet());
            Set<Long> stopped = relations(ids, ExecutionEventType.STOPPED_FROM).keySet();
            Map<Long, List<ExecutionEvent>> continued = relations(ids, ExecutionEventType.CONTINUED_FROM);
            Map<Long, Long> priorIds = new HashMap<>();
            active.forEach((root, run) -> {
                if (stopped.contains(run.id())) {
                    return;
                }
                List<ExecutionEvent> links = continued.getOrDefault(run.id(), List.of());
                if (run.questionMessageId() != null) {
                    if (links.isEmpty()) {
                        found.put(root, run.questionMessageId());
                    }
                } else if (links.size() == 1) {
                    Long prior = earlierId(links.getFirst().detail(), run.id());
                    if (prior != null) {
                        priorIds.put(root, prior);
                    }
                }
            });
            Map<Long, AgentExecution> prior = runs(priorIds.values());
            Map<Long, AgentExecution> parents = runs(prior.values().stream().map(AgentExecution::treeRootId).toList());
            Map<Long, AgentExecution> next = new HashMap<>();
            priorIds.forEach((root, id) -> {
                AgentExecution current = active.get(root);
                AgentExecution origin = prior.get(id);
                if (sameRoom(current, origin)) {
                    AgentExecution parent = parents.get(origin.treeRootId());
                    if (sameRoom(current, parent) && parent.id().equals(parent.treeRootId()) && parent.id() <= origin.id()
                        && parent.id() < current.id()) {
                        next.put(root, parent);
                    }
                }
            });
            active.clear();
            active.putAll(next);
        }
        return found;
    }


    private Map<Long, AgentExecution> runs(Collection<Long> ids) {
        List<Long> present = ids.stream().filter(Objects::nonNull).distinct().toList();
        return present.isEmpty() ? Map.of() : executions.findAllById(present).stream()
            .collect(Collectors.toMap(AgentExecution::id, Function.identity()));
    }


    private Map<Long, List<ExecutionEvent>> relations(Set<Long> ids, ExecutionEventType type) {
        return events.findByExecutionIdInAndEventTypeOrderByExecutionIdAscSequenceAsc(ids, type).stream()
            .collect(Collectors.groupingBy(ExecutionEvent::executionId));
    }


    private static boolean sameRoom(AgentExecution from, AgentExecution to) {
        return to != null && from.conversationId() != null && Objects.equals(from.userId(), to.userId())
            && Objects.equals(from.conversationId(), to.conversationId());
    }


    private static Long earlierId(String detail, Long executionId) {
        try {
            long id = Long.parseLong(detail);
            return id > 0 && id < executionId && Long.toString(id).equals(detail) ? id : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }


    /** 사용자가 카드에서 그만둔 일의 마무리 답을 쓰는 실행인가. */
    @Transactional(readOnly = true)
    public boolean stopped(Long executionId) {
        return originIn(executionId, ExecutionEventType.STOPPED_FROM).isPresent();
    }


    /** 그 실행의 질문 메시지 번호. 사람이 보낸 turn 이 아니거나 이어 두지 못했으면 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<Long> messageIdOf(Long executionId) {
        return questions.findMessageId(executionId);
    }


    /** 그 대화에 사람의 질문 없이 Hermes 로 보낸 루트 실행이 있는가. */
    @Transactional(readOnly = true)
    public boolean hasRunWithoutQuestion(Long conversationId) {
        return questions.countRunsWithoutQuestion(conversationId) > 0;
    }


    /** 그 대화에 사람의 질문 없이 Hermes 로 보낸 루트 실행 가운데 {@code since} 뒤에 시작한 것의 번호다. null 이면 대화 전체다. */
    @Transactional(readOnly = true)
    public List<Long> runsWithoutQuestion(Long conversationId, Instant since) {
        return questions.findRunIdsWithoutQuestion(conversationId, since);
    }


    private List<Long> messagesIn(List<Long> executionIds, ExecutionEventType type) {
        return events.findByExecutionIdInAndEventTypeOrderByExecutionIdAscSequenceAsc(executionIds, type).stream()
            .map(ExecutionEvent::detail).filter(Objects::nonNull).map(Long::valueOf).distinct().toList();
    }


    private Optional<Long> originIn(Long executionId, ExecutionEventType type) {
        return events.findByExecutionIdInAndEventTypeOrderByExecutionIdAscSequenceAsc(List.of(executionId), type).stream()
            .map(ExecutionEvent::detail).filter(Objects::nonNull).map(Long::valueOf).findFirst();
    }
}
