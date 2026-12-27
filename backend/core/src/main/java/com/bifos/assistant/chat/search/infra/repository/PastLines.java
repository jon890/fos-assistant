package com.bifos.assistant.chat.search.infra.repository;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;

/**
 * 지난 대화에서 찾을 줄을 주인의 조건으로만 읽는다.
 *
 * <p>읽은 줄은 바로 영속성 컨텍스트에서 뗀다. 떼지 않으면 한 번 찾는 동안 푼 본문 수천 줄이 트랜잭션이 끝날 때까지 메모리에 남는다.
 */
@Repository
@RequiredArgsConstructor
public class PastLines {
    private static final Set<SteerState> UNSENT = Arrays.stream(SteerState.values()).filter(SteerState::unsent).collect(Collectors.toUnmodifiableSet());

    private final ChatMessageRepository messages;
    private final EntityManager entityManager;


    /** 그 사용자의 찾을 줄 번호를 {@code before} 앞에서 최근 것부터 읽는다. */
    public List<Long> ids(Long owner, Collection<MessageRole> roles, long before, Instant from, Instant until, int limit) {
        return messages.findSearchableIds(owner, ConversationPurpose.CHECKS, UNSENT, roles, before, from, until, PageRequest.of(0, limit));
    }


    /** 그 번호 가운데 그 사용자가 지금 볼 수 있는 줄을 최근 것부터 읽는다. */
    public List<ChatMessage> lines(Long owner, Collection<Long> ids) {
        return ids.isEmpty() ? List.of() : detached(messages.findSearchable(owner, ConversationPurpose.CHECKS, UNSENT, ids));
    }


    /** 그 줄과 같은 대화의 앞 줄을 가까운 것부터 읽는다. 대화의 주인은 {@link #lines} 로 먼저 확인한다. */
    public List<ChatMessage> before(ChatMessage line, int limit) {
        return detached(messages.findUnitsBefore(line.conversationId(), line.id(), PageRequest.of(0, limit)));
    }


    /** 그 줄과 같은 대화의 뒤 줄을 가까운 것부터 읽는다. 대화의 주인은 {@link #lines} 로 먼저 확인한다. */
    public List<ChatMessage> after(ChatMessage line, int limit) {
        return detached(messages.findUnitsAfter(line.conversationId(), line.id(), PageRequest.of(0, limit)));
    }


    private List<ChatMessage> detached(List<ChatMessage> lines) {
        lines.forEach(entityManager::detach);
        return lines;
    }
}
