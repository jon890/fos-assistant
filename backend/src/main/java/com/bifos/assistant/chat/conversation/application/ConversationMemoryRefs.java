package com.bifos.assistant.chat.conversation.application;

import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.memory.application.dto.ConversationRef;
import com.bifos.assistant.memory.application.port.ConversationRefs;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 기억 출처 표시의 대화 링크를 푼다. 계약은 {@link ConversationRefs} 가 갖는다.
 *
 * <p>대화 화면은 기본 대화방만 그린다. 지난 보통 대화는 공개 식별자 없이 내보내 부르는 쪽이 실행 기록 화면으로 열게 한다. 점검 자리는 사용자에게 보이지 않아 뺀다.
 */
@Component
@RequiredArgsConstructor
class ConversationMemoryRefs implements ConversationRefs {
    private final ConversationRepository conversations;


    @Override
    public Map<Long, ConversationRef> openableBy(Long userId, Collection<Long> conversationIds) {
        Map<Long, ConversationRef> result = new HashMap<>();
        if (conversationIds.isEmpty()) {
            return result;
        }
        for (Conversation conversation : conversations.findAllById(conversationIds)) {
            if (!conversation.userId().equals(userId) || conversation.deletedAt() != null || conversation.purpose().isCheck()) {
                continue;
            }
            result.put(conversation.id(), new ConversationRef(conversation.purpose() == ConversationPurpose.ROOM ? conversation.publicId() : null));
        }
        return result;
    }
}
