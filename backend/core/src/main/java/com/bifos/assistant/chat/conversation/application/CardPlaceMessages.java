package com.bifos.assistant.chat.conversation.application;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.usage.execution.application.ExecutionAgentQuery;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 대화 카드를 그릴 자리를 정한다. 카드 목록은 종류마다 자리를 따로 셈하지 않고 여기서 받는다.
 *
 * <p>카드는 그것을 띄운 실행 트리의 루트가 남긴 답 아래에 놓는다({@link #answersOf}). 하위 실행이 띄운 카드도 웹이 루트 실행의 답에 맞추게 한다
 * (docs/features/connectors/chat-service-connection/design.md 의 「PR5 브라우저 카드」).
 *
 * <p>사람 차례가 된 일 카드는 그 시각에 대화의 마지막이던 메시지 아래로 옮긴다({@link #lastAt}, docs/features/agent/work-in-view/design.md 의
 * "옮길 자리 계산"). 답은 turn 이 끝날 때 저장되어, 그 turn 안에서 생긴 사람 차례보다 저장 시각이 늦다. 그래서 답은 저장 시각이 아니라 그 답을 만든 실행이 시작한 시각으로 본다.
 * 사람 메시지와 알림 줄은 저장 시각이다.
 */
@Component
@RequiredArgsConstructor
public class CardPlaceMessages {

    /** 그 시각 뒤에 저장된 답 가운데 실행 시작 시각을 볼 개수다. 그 시각에 돌던 turn 의 답은 바로 뒤에 저장되므로 앞쪽 몇 줄만 보면 된다. */
    private static final int LATER_ANSWERS = 20;

    private final ChatMessageRepository messages;
    private final AgentExecutionRepository executions;
    private final ExecutionAgentQuery trees;


    /**
     * 카드를 띄운 실행 번호마다 그 카드를 아래에 그릴 답의 실행 번호다. 실행 줄이 없는 번호는 맵에 없다.
     *
     * @param origin 카드를 띄운 실행 번호. 없으면 null
     */
    public <T> Map<Long, Long> answersOf(Collection<T> cards, Function<T, Long> origin) {
        return trees.treeRootIdsOf(cards.stream().map(origin).toList());
    }


    /** {@link #answersOf} 와 같고, 실행 줄이 없는 번호는 그 번호 자신을 낸다. 답을 꼭 가리켜야 하는 카드 목록이 쓴다. */
    public <T> Map<Long, Long> answersOrOriginsOf(Collection<T> cards, Function<T, Long> origin) {
        Map<Long, Long> answers = new HashMap<>();
        cards.stream().map(origin).filter(Objects::nonNull).forEach(id -> answers.put(id, id));
        answers.putAll(answersOf(cards, origin));
        return answers;
    }


    /** 그 대화에서 그 시각에 마지막이던 메시지 번호다. 그 시각 전의 메시지가 없으면 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<Long> lastAt(Long conversationId, Instant at) {
        Long saved = messages.findFirstByConversationIdAndCreatedAtLessThanEqualOrderByIdDesc(conversationId, at)
            .map(ChatMessage::id)
            .orElse(null);
        List<ChatMessage> later = messages.findByConversationIdAndIdGreaterThanAndRoleOrderByIdAsc(conversationId, saved == null ? 0L : saved,
            MessageRole.ASSISTANT, PageRequest.of(0, LATER_ANSWERS));
        List<Long> runIds = later.stream().map(ChatMessage::executionId).filter(Objects::nonNull).distinct().toList();
        Map<Long, Instant> starts = runIds.isEmpty() ? Map.of()
            : executions.findAllById(runIds).stream().collect(Collectors.toMap(AgentExecution::id, AgentExecution::startedAt,
                (first, second) -> first, HashMap::new));
        Long started = later.stream()
            .filter(message -> message.executionId() != null && starts.containsKey(message.executionId())
                && !starts.get(message.executionId()).isAfter(at))
            .map(ChatMessage::id)
            .max(Long::compare)
            .orElse(null);
        return Optional.ofNullable(started != null ? started : saved);
    }

}
