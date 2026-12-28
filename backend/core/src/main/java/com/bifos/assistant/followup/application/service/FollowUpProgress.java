package com.bifos.assistant.followup.application.service;

import com.bifos.assistant.chat.conversation.application.ConversationPublicIdLookup;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.followup.application.dto.StartedWork;
import com.bifos.assistant.followup.application.port.PaymentTodoStates;
import com.bifos.assistant.followup.application.port.StartedWorkStates;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.domain.StartDetail;
import com.bifos.assistant.followup.infra.FollowUpStartDetails;
import com.bifos.assistant.followup.infra.repository.FollowUpRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 비서가 진행 중인 할 일과 그 일이 도는 대화를 정한다(docs/features/proactive/attention/flow.md 의 「진행 중」). 할 일 조회와 두 번 누르기 막기가 함께 쓴다.
 *
 * <p>상태를 저장하지 않고 읽을 때 정한다. 단추로 보낸 글이 대기 중이거나, 그 글로 시작한 실행이 돌거나, 사람 차례의 카드나 맡긴 하위 일이 남았으면 진행 중이다. 결제 할 일은 결제
 * 묶음이 이어 가는 중인지도 본다. 할 일이 늘어도 조회 수가 늘지 않게 대화마다 한 번에 읽는다.
 */
@Service
@RequiredArgsConstructor
public class FollowUpProgress {

    private final FollowUpRepository followUps;
    private final FollowUpStartDetails details;
    private final ConversationPublicIdLookup conversationIds;
    private final PendingMessageStore pendingRows;
    private final ChatMessageRepository messages;
    private final AgentExecutionRepository executions;
    private final TurnCancellation turns;
    private final StartedWorkStates startedWorks;
    /** 구현이 없는 검사 문맥에서는 비어 있다. */
    private final ObjectProvider<PaymentTodoStates> payments;


    /**
     * 요청자의 할 일 가운데 진행 중인 것과 그 일이 도는 대화다. 닫힌 할 일과 남의 할 일은 들지 않는다.
     *
     * @return 할 일의 공개 식별자마다 대화의 공개 식별자
     */
    @Transactional(readOnly = true)
    public Map<UUID, UUID> of(CurrentUser user, Collection<UUID> followUpIds) {
        return followUpIds.isEmpty() ? Map.of() : running(user, followUps.findByUserIdAndPublicIdIn(user.id(), followUpIds));
    }


    /** 읽어 둔 할 일로 {@link #of} 를 정한다. 누르는 요청이 잠근 줄로 부른다. */
    @Transactional(readOnly = true)
    public Map<UUID, UUID> running(CurrentUser user, Collection<FollowUp> rows) {
        List<FollowUp> open = rows.stream().filter(row -> row.status().open()).toList();
        List<Begun> begun = open.stream()
            .flatMap(row -> details.read(row).map(StartDetail::started).map(started -> new Begun(row.publicId(), started)).stream())
            .toList();
        Map<UUID, Long> paying = paying(open);
        if (begun.isEmpty() && paying.isEmpty()) {
            return Map.of();
        }
        Map<Long, UUID> rooms = conversationIds.activePublicIdsOf(
            Stream.concat(begun.stream().map(Begun::conversationId), paying.values().stream()).collect(Collectors.toSet()));
        Map<UUID, UUID> found = new HashMap<>();
        begun.stream().collect(Collectors.groupingBy(Begun::conversationId)).forEach((conversationId, its) -> {
            if (rooms.containsKey(conversationId)) {
                runningIn(user, conversationId, its).forEach(id -> found.put(id, rooms.get(conversationId)));
            }
        });
        paying.forEach((id, conversationId) -> {
            if (rooms.containsKey(conversationId)) {
                found.putIfAbsent(id, rooms.get(conversationId));
            }
        });
        return found;
    }


    /** 그 시작이 넣은 글이 대기 줄이나 대화에 남았는가. 대기 글을 취소한 뒤 시작 표시를 지워도 되는지 본다. */
    @Transactional(readOnly = true)
    public boolean delivered(FollowUp row, StartDetail.Started started) {
        Begun begun = new Begun(row.publicId(), started);
        return !waiting(started.conversationId(), List.of(begun)).isEmpty() || !sent(started.conversationId(), List.of(begun)).isEmpty();
    }


    /** 이어 가는 중인 결제 할 일마다 그 결제의 대화다. */
    private Map<UUID, Long> paying(List<FollowUp> open) {
        List<FollowUp> rows = open.stream().filter(row -> row.paymentActionId() != null).toList();
        PaymentTodoStates states = rows.isEmpty() ? null : payments.getIfAvailable();
        if (states == null) {
            return Map.of();
        }
        Map<Long, Long> conversations = states.running(rows.stream().map(FollowUp::paymentActionId).toList());
        return rows.stream().filter(row -> conversations.containsKey(row.paymentActionId()))
            .collect(Collectors.toMap(FollowUp::publicId, row -> conversations.get(row.paymentActionId())));
    }


    /** 대기 줄에서 빼는 것과 메시지로 남기는 것은 한 트랜잭션이다. 대기 줄을 먼저 읽으면 그 사이의 글을 놓치지 않는다. */
    private Set<UUID> runningIn(CurrentUser user, Long conversationId, List<Begun> begun) {
        Set<UUID> running = new HashSet<>(waiting(conversationId, begun));
        Map<UUID, Long> sent = sent(conversationId, begun.stream().filter(its -> !running.contains(its.followUpId())).toList());
        if (sent.isEmpty()) {
            return running;
        }
        Map<Long, List<AgentExecution>> runs = executions.findByConversationIdAndQuestionMessageIdIn(conversationId, Set.copyOf(sent.values())).stream()
            .collect(Collectors.groupingBy(AgentExecution::questionMessageId));
        // 메시지를 남긴 뒤 실행 줄을 만들기 전이면 turn 잠금으로 안다. 잠금도 없으면 실행을 만들지 못하고 끝났다
        boolean turnOpen = turns.findByConversation(conversationId).isPresent();
        Set<Long> left = new HashSet<>();
        List<StartedWork> answered = new ArrayList<>();
        for (Long messageId : Set.copyOf(sent.values())) {
            List<AgentExecution> its = runs.getOrDefault(messageId, List.of());
            if (its.isEmpty() ? turnOpen : its.stream().anyMatch(run -> run.status() == ExecutionStatus.RUNNING)) {
                left.add(messageId);
            } else if (!its.isEmpty()) {
                answered.add(new StartedWork(messageId, its.stream().map(AgentExecution::treeRootId).collect(Collectors.toSet())));
            }
        }
        if (!answered.isEmpty()) {
            // 답을 마쳤어도 그 시작에서 나온 사람 차례의 카드나 맡긴 하위 일이 남았을 수 있다
            left.addAll(startedWorks.unfinished(user, conversationId, answered));
        }
        sent.forEach((followUpId, messageId) -> {
            if (left.contains(messageId)) {
                running.add(followUpId);
            }
        });
        return running;
    }


    private Set<UUID> waiting(Long conversationId, List<Begun> begun) {
        List<String> queued = pendingRows.read(conversationId).items().stream()
            .flatMap(item -> Optional.ofNullable(item.resume()).stream())
            .flatMap(ref -> Optional.ofNullable(ref.followUp()).stream())
            .toList();
        return begun.stream().map(Begun::followUpId).filter(id -> queued.contains(id.toString())).collect(Collectors.toSet());
    }


    /** 시작마다 그 시작이 남긴 마지막 사용자 메시지다. 보내지 않았거나 대화를 정리했으면 들지 않는다. */
    private Map<UUID, Long> sent(Long conversationId, List<Begun> begun) {
        if (begun.isEmpty()) {
            return Map.of();
        }
        long after = begun.stream().mapToLong(its -> its.started().afterMessageId()).min().orElseThrow();
        List<ChatMessage> said = messages.findByConversationIdAndIdGreaterThanAndRoleAndSentPartsIsNotNullOrderByIdDesc(
            conversationId, after, MessageRole.USER).stream().filter(message -> message.sentParts() != null).toList();
        Map<UUID, Long> found = new HashMap<>();
        begun.forEach(its -> said.stream()
            .filter(message -> message.id() > its.started().afterMessageId()
                && message.sentParts().resumes().stream().anyMatch(ref -> ref.startedFrom(its.followUpId())))
            .findFirst()
            .ifPresent(message -> found.put(its.followUpId(), message.id())));
        return found;
    }


    /** 시작 표시가 있는 할 일이다. */
    private record Begun(UUID followUpId, StartDetail.Started started) {

        private Long conversationId() {
            return started.conversationId();
        }
    }
}
