package com.bifos.assistant.chat.conversation.application;

import com.bifos.assistant.chat.conversation.application.dto.ConversationFact;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 번호 목록으로 그 사용자 대화의 종류와 지운 여부를 한 번에 읽는다. 지운 대화도 읽는다. 남의 대화는 맵에 없다. */
@Service
@RequiredArgsConstructor
public class ConversationFacts {
    private final ConversationRepository conversations;


    @Transactional(readOnly = true)
    public Map<Long, ConversationFact> of(Long userId, Collection<Long> ids) {
        List<Long> present = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (present.isEmpty()) {
            return Map.of();
        }
        return facts(conversations.findByUserIdAndIdIn(userId, present), ConversationFact::id);
    }


    @Transactional(readOnly = true)
    public Map<UUID, ConversationFact> byPublicIds(Long userId, Collection<UUID> publicIds) {
        List<UUID> present = publicIds.stream().filter(Objects::nonNull).distinct().toList();
        if (present.isEmpty()) {
            return Map.of();
        }
        return facts(conversations.findByUserIdAndPublicIdIn(userId, present), ConversationFact::publicId);
    }


    private static <K> Map<K, ConversationFact> facts(List<Conversation> rows, Function<ConversationFact, K> key) {
        return rows.stream()
            .map(row -> new ConversationFact(row.id(), row.publicId(), row.purpose(), row.deletedAt() != null || row.purgedAt() != null))
            .collect(Collectors.toMap(key, fact -> fact));
    }
}
