package com.bifos.assistant.chat.turn.application;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.transaction.annotation.Transactional;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.chat.conversation.application.TypedMessages;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 로그인이나 결제 카드를 마친 뒤 연 실행이 이어 가는 앞 실행을 읽는다. 결제의 같은 구매 판정과 할 일 결과의 거슬러 찾기, 연결을 마친 뒤 사용자의 글 찾기가 함께 쓴다.
 *
 * <p>번호는 화면이 보낸 값일 수 있다. 같은 사용자의 같은 대화인지는 부르는 쪽이 본다.
 */
@Component
@RequiredArgsConstructor
public class ContinuedRuns {

    private final ExecutionQuestions questions;
    private final ChatMessageRepository messages;
    private final AgentExecutionRepository executions;
    private final TurnQuestions asked;
    private final TypedMessages typed;


    /** 카드 글이 연 실행이면 그 글에 적힌 실행들이고, 질문 없이 이어 갔거나 카드에서 그만둔 뒤의 마무리 답을 쓰는 실행이면 저장해 둔 앞 실행이다. 이어 간 실행이 아니면 비어 있다. */
    public Set<Long> idsOf(AgentExecution run) {
        return run.questionMessageId() == null ? questions.continuedFrom(run.id()).map(Set::of).orElse(Set.of())
            : messages.findById(run.questionMessageId()).map(ChatMessage::continuedExecutionIds).orElse(Set.of());
    }


    /**
     * 그 실행이 이어 가는 앞 실행들이다. 카드가 적어 둔 앞 실행과, 같은 질문을 이은 앞 실행을 거슬러 모은다. 사용자가 부탁한 일은 카드를 마친 뒤의 실행이 앞 실행 번호
     * 대신 처음 질문을 이으므로 둘을 함께 본다. 다른 사용자나 다른 대화의 실행은 넣지 않고, 이어 간 실행이 아니면 비어 있다.
     */
    @Transactional(readOnly = true)
    public Set<Long> before(AgentExecution run) {
        Set<Long> found = new HashSet<>();
        Deque<AgentExecution> next = new ArrayDeque<>(List.of(run));
        while (!next.isEmpty()) {
            AgentExecution each = next.poll();
            Set<Long> ids = new HashSet<>(idsOf(each));
            if (each.conversationId() != null) {
                questions.messageIdOf(each.id()).ifPresent(question -> ids.addAll(questions.runsOf(each.conversationId(), question)));
            }
            executions.findAllById(ids).stream()
                .filter(before -> before.id() < each.id() && Objects.equals(before.userId(), run.userId())
                    && Objects.equals(before.conversationId(), run.conversationId()))
                .filter(before -> found.add(before.id())).forEach(next::add);
        }
        return found;
    }


    /**
     * 그 실행이 하던 일을 부탁한 글부터 {@code until} 까지 사용자가 그 대화에 쓴 글이다. 보낸 순서다. 카드가 열린 뒤에 덧붙인 부탁도 든다. 어느 글이 할 일인지는 가려내지 않는다.
     *
     * <p>처음 글에서 비서가 쓴 시작 글은 뺀다. 처음 글을 하나로 정하지 못하거나 다른 대화에 있으면 카드가 열린 뒤의 글만 함께 준다.
     *
     * @param executionId 카드를 띄운 실행. 맡긴 실행이면 그 트리의 루트부터 본다
     * @param opened 카드를 처음 만든 시각. 다시 펼치면 넘긴 시각은 바뀌므로 그것을 주지 않는다. 다시 펼치게 한 부탁이 빠진다
     * @param until 카드를 닫은 시각. 지금 닫는 중이면 null 이고 지금까지의 글을 모두 준다
     */
    @Transactional(readOnly = true)
    public List<String> requests(Long executionId, Long userId, Long conversationId, Instant opened, Instant until) {
        Optional<AgentExecution> first = firstRun(executionId, userId);
        Optional<ChatMessage> start = first.flatMap(run -> questions.messageIdOf(run.id())).flatMap(messages::findById)
            .filter(message -> Objects.equals(message.conversationId(), conversationId));
        List<String> requests = new ArrayList<>();
        first.flatMap(run -> asked.saidByUser(run.id(), userId)).ifPresent(requests::add);
        typed.since(userId, conversationId, start.map(ChatMessage::createdAt).orElse(opened)).stream()
            .filter(message -> until == null || !message.createdAt().isAfter(until))
            .filter(message -> start.isEmpty() || !Objects.equals(message.id(), start.get().id()))
            .forEach(message -> requests.add(String.join("\n", message.typed())));
        return requests;
    }


    /** 이어 가기를 거슬러 올라간 처음 실행이다. 같은 사용자의 실행만 따라간다. 앞 실행이 여럿이라 하나로 정하지 못하면 비어 있다. */
    private Optional<AgentExecution> firstRun(Long executionId, Long userId) {
        Set<Long> seen = new HashSet<>();
        Long next = executionId;
        while (next != null) {
            AgentExecution run = executions.findById(next).filter(found -> Objects.equals(found.userId(), userId)).orElse(null);
            if (run != null && !run.id().equals(run.treeRootId())) {
                run = executions.findById(run.treeRootId()).filter(found -> Objects.equals(found.userId(), userId)).orElse(null);
            }
            if (run == null || !seen.add(run.id())) {
                return Optional.empty();
            }
            Set<Long> before = idsOf(run);
            if (before.isEmpty()) {
                return Optional.of(run);
            }
            next = before.size() == 1 ? before.iterator().next() : null;
        }
        return Optional.empty();
    }
}
