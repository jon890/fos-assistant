package com.bifos.assistant.chat.turn.application;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.transaction.annotation.Transactional;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.application.TypedMessages;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.UnreadablePendingMessagesException;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 로그인이나 결제 카드를 마친 뒤 연 실행이 이어 가는 앞 실행을 읽는다. 결제의 같은 구매 판정과 할 일 결과의 거슬러 찾기, 연결을 마친 뒤 사용자의 글 찾기가 함께 쓴다.
 *
 * <p>번호는 화면이 보낸 값일 수 있다. 같은 사용자의 같은 대화인지는 부르는 쪽이 본다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContinuedRuns {

    /** 사용자가 답을 멈춘 글 앞에 붙이는 표시다. 비서가 하지 않은 부탁으로 보고 다시 하지 않게 한다. */
    public static final String STOPPED = "[사용자가 답을 멈춘 글]";

    /** 기다리던 일을 안내받지 않은 답을 멈추려고 쓴 글 앞에 붙이는 표시다. 비서가 그 일을 그만두라는 글로 읽지 않게 한다. */
    public static final String OTHER_STOP = "[이 일이 아니라 그때 나오던 다른 답을 멈추려고 쓴 글]";

    private final ExecutionQuestions questions;
    private final ChatMessageRepository messages;
    private final AgentExecutionRepository executions;
    private final TurnQuestions asked;
    private final TypedMessages typed;
    private final PendingMessageStore pending;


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
     * @param until 카드를 닫은 시각. 지금 닫는 중이거나 닫은 뒤의 글도 볼 때면 null 이고 지금까지의 글을 모두 준다
     */
    @Transactional(readOnly = true)
    public List<String> requests(Long executionId, Long userId, Long conversationId, Instant opened, Instant until) {
        return requests(executionId, userId, conversationId, opened, until, (conversation, said) -> Map.of());
    }


    /**
     * {@link #requests} 와 같고 지금까지의 글을 모두 주며, {@code waitingSince} 뒤에 시작했고 기다리던 일을 안내받지 않은 답을 멈추려 한 글 앞에 {@link #OTHER_STOP} 을
     * 붙인다. 그 글로는 이어 가기를 끝내지 않으므로({@link #stoppedLate}) 비서도 그렇게 읽게 한다. 어느 답을 멈추려던 글인지는 저장한 실행 번호로 안다.
     *
     * <p>답은 두고 맡긴 일 하나만 그만둔 글에도 그때 돌던 실행 번호가 남는다. 이어 갈 일의 일부를 그만둔 글일 수 있으므로, 답이 멈추지 않았으면 붙이지 않는다.
     *
     * @param waitingSince 카드를 닫아 연결 준비를 기다리기 시작한 시각
     */
    @Transactional(readOnly = true)
    public List<String> requestsAfterWaiting(Long executionId, Long userId, Long conversationId, Instant opened, Instant waitingSince) {
        return requests(executionId, userId, conversationId, opened, null, (conversation, said) -> said.stream()
            .filter(ContinuedRuns::unsent)
            .filter(message -> runToStop(message, waitingSince)
                .filter(run -> message.steerState() == SteerState.ALREADY_DONE || run.status() == ExecutionStatus.CANCELLED)
                .filter(run -> !questions.wasToldWaiting(run.id())).isPresent())
            .collect(Collectors.toMap(ChatMessage::id, message -> OTHER_STOP)));
    }


    /**
     * {@link #requests} 와 같고 지금까지의 글을 모두 주며, 사용자가 답을 멈춘 글 앞에 {@link #STOPPED} 를 붙인다. 이 표시의 뜻을 설명하는 지시문 {@code login-continue}
     * 와 함께 줄 때만 쓴다.
     */
    @Transactional(readOnly = true)
    public List<String> requestsWithStops(Long executionId, Long userId, Long conversationId, Instant opened) {
        // 답을 멈추게 한 글(「그만해」)은 멈춘 답에 이어져 있어도 표시하지 않는다. 표시하면 그만두라는 말이 멈춘 부탁으로 읽힌다
        return requests(executionId, userId, conversationId, opened, null, (conversation, said) -> {
            Set<Long> stopped = stopped(conversation, said);
            return said.stream().filter(message -> !unsent(message) && stopped.contains(message.id()))
                .collect(Collectors.toMap(ChatMessage::id, message -> STOPPED));
        });
    }


    /** @param marks 대화 번호와 글을 받아 앞에 표시를 붙일 글의 번호와 그 표시를 준다 */
    private List<String> requests(Long executionId, Long userId, Long conversationId, Instant opened, Instant until,
        BiFunction<Long, List<ChatMessage>, Map<Long, String>> marks) {
        Optional<AgentExecution> first = firstRun(executionId, userId);
        Optional<ChatMessage> asking = first.flatMap(run -> questions.messageIdOf(run.id())).flatMap(messages::findById);
        Optional<ChatMessage> start = asking.filter(message -> Objects.equals(message.conversationId(), conversationId));
        List<String> requests = new ArrayList<>();
        first.flatMap(run -> asked.saidByUser(run.id(), userId))
            .map(text -> asking.map(message -> marked(message, text, marks.apply(message.conversationId(), List.of(message)))).orElse(text)).ifPresent(requests::add);
        List<ChatMessage> later = typed.since(userId, conversationId, start.map(ChatMessage::createdAt).orElse(opened)).stream()
            .filter(message -> until == null || !message.createdAt().isAfter(until))
            .filter(message -> start.isEmpty() || !Objects.equals(message.id(), start.get().id()))
            .toList();
        Map<Long, String> marked = marks.apply(conversationId, later);
        later.forEach(message -> requests.add(marked(message, String.join("\n", message.typed()), marked)));
        return requests;
    }


    private static String marked(ChatMessage message, String text, Map<Long, String> marks) {
        String mark = marks.get(message.id());
        return mark == null ? text : mark + " " + text;
    }


    /** 답을 멈추려 한 글이라 비서에게 보내지 않은 글인가. */
    private static boolean unsent(ChatMessage message) {
        return message.steerState() != null && message.steerState().unsent();
    }


    /** 그 글이 멈추려 한 실행이다. {@code since} 앞에 시작한 실행이면 비어 있다. */
    private Optional<AgentExecution> runToStop(ChatMessage message, Instant since) {
        return Optional.ofNullable(message.steerExecutionId()).flatMap(executions::findById).filter(run -> !run.startedAt().isBefore(since));
    }


    /** 끼워 넣은 글이 다음 차례로 넘어갔는가. 끼워 넣었던 실행 번호는 그대로 남으므로 그 실행이 아니라 넘어간 실행({@code carriedInto})으로 본다. */
    private static boolean movedToNextTurn(ChatMessage message) {
        return message.steerState() == SteerState.RESENT || message.steerState() == SteerState.CARRIED_OVER;
    }


    /** 마지막 답을 사용자가 멈춘 글의 번호다. 다시 시도한 글은 마지막 실행으로 본다. 도는 답에 끼워 넣었거나 다른 글과 함께 넘어온 글은 그 답을 따른다. */
    private Set<Long> stopped(Long conversationId, List<ChatMessage> said) {
        if (said.isEmpty()) {
            return Set.of();
        }
        Map<Long, AgentExecution> last = new HashMap<>();
        executions.findByConversationIdAndQuestionMessageIdIn(conversationId, said.stream().map(ChatMessage::id).toList())
            .forEach(run -> last.merge(run.questionMessageId(), run, (one, other) -> one.id() > other.id() ? one : other));
        said.stream().filter(message -> message.steerExecutionId() != null && !movedToNextTurn(message) && !last.containsKey(message.id()))
            .forEach(message -> executions.findById(message.steerExecutionId()).ifPresent(run -> last.put(message.id(), run)));
        Set<Long> stopped = new HashSet<>();
        Set<Long> runs = new HashSet<>();
        last.forEach((message, run) -> {
            if (run.status() == ExecutionStatus.CANCELLED) {
                stopped.add(message);
                runs.add(run.id());
            }
        });
        if (!runs.isEmpty()) {
            stopped.addAll(questions.carriedInto(List.copyOf(runs)));
        }
        return stopped;
    }


    /**
     * 사용자가 직접 썼지만 다음 차례를 기다리느라 아직 답하지 않은 글이다. 보낸 순서다. 카드를 마친 뒤의 이어 가기는 이 글보다 먼저 열리므로, 그만두라는 글을 놓치지 않게 함께 준다.
     * 대기 줄이 깨져 읽지 못하면 비어 있다.
     */
    public List<String> waiting(Long conversationId) {
        try {
            return pending.read(conversationId).items().stream()
                .filter(item -> item.source() == TextSource.PERSON)
                .map(PendingMessage::content).toList();
        } catch (UnreadablePendingMessagesException ex) {
            log.warn("대기 줄을 읽지 못해 기다리는 글 없이 이어 간다 conversationId={}", conversationId, ex);
            return List.of();
        }
    }


    /**
     * 사용자가 그 시각 뒤 마지막으로 쓴 글이, 그 시각 뒤에 시작한 답을 멈추려 했지만 답이 먼저 끝난 중지 글인가. 중지인지는 답 중 글을 판단한 모델이 정했다. 비서에게 가지 않은 글이라 비서는
     * 모른다. 그 시각에 이미 돌던 답이나, 맡긴 결과를 전하는 답과 다른 로그인 카드를 이어 간 답처럼 기다리던 일을 안내받지 않은 실행의 중지는 아니다. 무슨 글이 그 답을 열었는지는
     * 보지 않는다.
     */
    @Transactional(readOnly = true)
    public boolean stoppedLate(Long userId, Long conversationId, Instant since) {
        List<ChatMessage> said = typed.since(userId, conversationId, since);
        if (said.isEmpty() || said.getLast().steerState() != SteerState.ALREADY_DONE) {
            return false;
        }
        return runToStop(said.getLast(), since).filter(run -> questions.wasToldWaiting(run.id())).isPresent();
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
