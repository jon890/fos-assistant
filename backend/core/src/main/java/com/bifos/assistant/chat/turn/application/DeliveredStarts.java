package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryReads;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryRecorder;
import com.bifos.assistant.chat.delivery.application.dto.DeliveryItemRef;
import com.bifos.assistant.chat.delivery.application.dto.ResultOrigin;
import com.bifos.assistant.chat.delivery.application.port.AutoTurnResultSource;
import com.bifos.assistant.chat.reply.application.OpenAsks;
import com.bifos.assistant.chat.turn.application.dto.StartedMessage;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * 자동으로 전한 결과가 할 일의 「지금 하기」 에서 시작한 일의 것인지 거슬러 찾는다(docs/features/proactive/attention/flow.md).
 *
 * <p>결과를 맡긴 실행에서 그 루트의 질문으로 간다. 질문이 비서의 선택 카드에 한 답이면 카드를 낸 실행으로, 질문 없이 앞 결과를 전한 실행이면 그 결과를 맡긴 실행으로
 * 한 번 더 간다. 같은 사용자와 같은 대화 밖으로는 가지 않고, 길이 갈라져 시작 메시지를 하나로 정하지 못하면 모르는 것으로 본다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeliveredStarts {

    static final String HEADER = "[결과가 온 할 일]";
    static final String INSTRUCTION = "이 결과는 사용자가 위 할 일의 「지금 하기」 를 눌러 시작한 일에서 나왔다. 줄마다 할 일의 key 와 그때 보낸 글이다. "
        + "보낸 글이 부탁한 일을 이 결과로 모두 마쳤으면 답을 쓰기 전에 follow_up_done 의 follow_up 에 그 줄의 key 를 그대로 주어 그 할 일을 끝낸다. "
        + "줄이 여럿이면 보낸 글과 결과를 견주어 마친 할 일만 끝낸다. 부탁을 이루지 못했거나 로그인, 승인, 사용자의 선택, 다른 하위 작업이 남았으면 부르지 않는다.";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ResultDeliveryReads deliveries;
    private final List<AutoTurnResultSource> sources;
    private final AgentExecutionRepository executions;
    private final ExecutionQuestions questions;
    private final ChatMessageRepository messages;
    private final OpenAsks asks;


    /**
     * 결과를 전하는 그 실행이 끝낼 수 있는 할 일의 공개 식별자들이다. 결과를 전하는 실행이 아니거나 시작한 할 일이 없거나 결과가 성공이 아니면 비어 있다.
     */
    @Transactional(readOnly = true)
    public Set<String> finishableBy(Long userId, Long conversationId, Long executionId) {
        return finishable(userId, conversationId, deliveries.itemsDeliveredBy(conversationId, executionId)).stream()
            .flatMap(started -> started.followUps().stream())
            .collect(Collectors.toUnmodifiableSet());
    }


    /** 결과를 전하는 입력 뒤에 붙일 구역이다. 끝낼 수 있는 할 일이 없으면 빈 글이다. 찾지 못해도 결과 전달을 막지 않는다. */
    @Transactional(readOnly = true)
    public String sectionOf(Long userId, Long conversationId, List<DeliveryItemRef> items) {
        List<StartedMessage> found = finishable(userId, conversationId, items);
        if (found.isEmpty()) {
            return "";
        }
        StringBuilder text = new StringBuilder("\n\n").append(HEADER).append('\n');
        // 글의 줄바꿈이 다른 할 일의 줄처럼 보이지 않게 JSON 글로 한 줄에 적는다
        found.forEach(started -> started.texts().forEach((id, sent) -> text.append("follow-up:").append(id)
            .append(" 보낸 글: ").append(JSON.writeValueAsString(sent)).append('\n')));
        return text.append(INSTRUCTION).toString();
    }


    /**
     * 시작 메시지마다 이번에 전한 결과의 성공을 본다. 글 하나인 메시지는 결과가 모두 성공이어야 한다. 합쳐진 메시지는 어느 결과가 어느 글의 것인지 서버가 몰라 하나라도
     * 성공이면 열고 비서가 고른다.
     */
    private List<StartedMessage> finishable(Long userId, Long conversationId, List<DeliveryItemRef> items) {
        Scope scope = new Scope(userId, conversationId);
        Map<Long, StartedMessage> starts = new LinkedHashMap<>();
        Map<Long, List<Boolean>> outcomes = new LinkedHashMap<>();
        for (ResultOrigin origin : originsOf(scope, items)) {
            startOf(scope, origin, new HashSet<>()).ifPresent(started -> {
                starts.put(started.messageId(), started);
                outcomes.computeIfAbsent(started.messageId(), ignored -> new ArrayList<>()).add(origin.succeeded());
            });
        }
        return starts.values().stream()
            .filter(started -> started.merged()
                ? outcomes.get(started.messageId()).contains(true)
                : !outcomes.get(started.messageId()).contains(false))
            .toList();
    }


    private List<ResultOrigin> originsOf(Scope scope, List<DeliveryItemRef> items) {
        Map<String, List<String>> keys = items.stream().collect(Collectors.groupingBy(
            DeliveryItemRef::source, LinkedHashMap::new, Collectors.mapping(DeliveryItemRef::resultKey, Collectors.toList())));
        List<ResultOrigin> found = new ArrayList<>();
        keys.forEach((source, its) -> {
            if (ResultDeliveryRecorder.DELEGATION_SOURCE.equals(source)) {
                its.stream().flatMap(key -> execution(scope, key).stream())
                    .forEach(run -> found.add(new ResultOrigin(run.id(), null, run.status() == ExecutionStatus.SUCCEEDED)));
                return;
            }
            sources.stream().filter(candidate -> candidate.source().equals(source)).findFirst()
                .ifPresent(candidate -> found.addAll(candidate.originsOf(scope.conversationId(), scope.userId(), its)));
        });
        return found;
    }


    private Optional<StartedMessage> startOf(Scope scope, ResultOrigin origin, Set<Long> seen) {
        if (origin.questionMessageId() != null) {
            return messages.findById(origin.questionMessageId()).flatMap(message -> startOf(scope, message, seen));
        }
        return origin.executionId() == null ? Optional.empty() : startOf(scope, origin.executionId(), seen);
    }


    private Optional<StartedMessage> startOf(Scope scope, Long executionId, Set<Long> seen) {
        Optional<Long> root = executions.findById(executionId).filter(scope::owns).map(AgentExecution::treeRootId).filter(seen::add);
        if (root.isEmpty()) {
            return Optional.empty();
        }
        Optional<Long> asked = questions.messageIdOf(root.get());
        if (asked.isPresent()) {
            return messages.findById(asked.get()).flatMap(message -> startOf(scope, message, seen));
        }
        List<ResultOrigin> earlier = originsOf(scope, deliveries.itemsDeliveredBy(scope.conversationId(), root.get()));
        // 앞 결과의 성공은 보지 않는다. 실패한 결과를 받은 비서가 방법을 바꿔 다시 맡긴 일이 이번에 성공했을 수 있다
        return single(earlier.stream().map(origin -> startOf(scope, origin, new HashSet<>(seen))).toList());
    }


    private Optional<StartedMessage> startOf(Scope scope, ChatMessage message, Set<Long> seen) {
        if (message.role() != MessageRole.USER || !scope.conversationId().equals(message.conversationId())
            || !scope.userId().equals(message.senderUserId())) {
            return Optional.empty();
        }
        Optional<StartedMessage> started = started(message);
        return started.isPresent() ? started : single(answeredRuns(message).stream()
            .map(run -> startOf(scope, run, new HashSet<>(seen))).toList());
    }


    /** 그 글이 답한 선택 카드를 낸 실행들이다. 가리킨 답과 바로 앞의 답 가운데 카드에 실제로 답한 것만 든다. */
    private Set<Long> answeredRuns(ChatMessage message) {
        SentParts parts = message.sentParts();
        Set<Long> pointed = new LinkedHashSet<>();
        if (message.reply() != null && message.reply().messageId() != null) {
            pointed.add(message.reply().messageId());
        }
        if (parts != null) {
            parts.parts().stream().map(SentParts.Part::replyMessageId).filter(id -> id != null).forEach(pointed::add);
        }
        Stream<ChatMessage> before = messages.findFirstByConversationIdAndIdLessThanAndRoleInAndSteerStateIsNullOrderByIdDesc(
            message.conversationId(), message.id(), List.of(MessageRole.ASSISTANT)).stream();
        Stream<ChatMessage> answers = pointed.isEmpty() ? Stream.empty()
            : messages.findByConversationIdAndIdIn(message.conversationId(), pointed).stream();
        return Stream.concat(before, answers).map(ChatMessage::executionId)
            .filter(run -> run != null && asks.repliesTo(message.conversationId(), List.of(run)).contains(message.id()))
            .collect(Collectors.toCollection(LinkedHashSet::new));
    }


    private static Optional<StartedMessage> started(ChatMessage message) {
        SentParts parts = message.sentParts();
        List<ResumeRef> followUps = parts == null ? List.of() : parts.resumes().stream().filter(ref -> ref.followUp() != null).toList();
        if (followUps.isEmpty()) {
            return Optional.empty();
        }
        Map<String, String> texts = new LinkedHashMap<>();
        followUps.forEach(ref -> texts.put(ref.followUp(), parts.mergedTextOf(ref, message.content()).orElse(message.content())));
        return Optional.of(new StartedMessage(message.id(), texts, parts.parts().size() > 1));
    }


    /** 모든 길이 같은 시작 메시지로 갈 때만 그 메시지다. */
    private static Optional<StartedMessage> single(List<Optional<StartedMessage>> found) {
        boolean same = !found.isEmpty() && found.stream().allMatch(Optional::isPresent)
            && found.stream().map(started -> started.get().messageId()).distinct().count() == 1;
        return same ? found.getFirst() : Optional.empty();
    }


    private Optional<AgentExecution> execution(Scope scope, String key) {
        try {
            return executions.findById(Long.valueOf(key)).filter(scope::owns);
        } catch (NumberFormatException ex) {
            log.warn("실행 번호로 읽지 못하는 위임 결과 항목을 뺀다");
            return Optional.empty();
        }
    }


    /** 거슬러 가는 동안 벗어나지 않는 사용자와 대화다. */
    private record Scope(Long userId, Long conversationId) {

        boolean owns(AgentExecution execution) {
            return userId.equals(execution.userId()) && conversationId.equals(execution.conversationId());
        }
    }
}
