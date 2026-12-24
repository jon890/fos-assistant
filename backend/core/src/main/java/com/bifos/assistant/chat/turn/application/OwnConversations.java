package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.Collection;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 요청자의 지우지 않은 대화를 읽는다. 다른 패키지가 대화의 저장소를 바로 import 하지 않도록 읽기 메서드만 둔다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class OwnConversations {

    private final ConversationRepository conversations;


    /**
     * 번호들 가운데 요청자의 것이고 지우지 않은 대화만 번호로 묶어 낸다.
     *
     * <p>빈 {@code in} 절은 데이터베이스마다 다르게 동작하므로 번호가 비면 읽지 않는다.
     */
    public Map<Long, Conversation> activeOf(CurrentUser user, Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return conversations.findAllById(ids).stream()
            .filter(conversation -> user.id().equals(conversation.userId()))
            .filter(conversation -> conversation.deletedAt() == null)
            .collect(Collectors.toMap(Conversation::id, Function.identity()));
    }
}
