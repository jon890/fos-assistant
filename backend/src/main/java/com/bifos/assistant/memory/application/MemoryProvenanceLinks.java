package com.bifos.assistant.memory.application;

import com.bifos.assistant.memory.application.dto.ConversationRef;
import com.bifos.assistant.memory.application.dto.ProvenanceLink;
import com.bifos.assistant.memory.application.port.ConversationRefs;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 기억마다 출처 표시와 그 대화로 가는 길을 푼다(memory-capture-rules 설계 「출처 표시」).
 *
 * <p>요청자가 주인인 지우지 않은 대화만 링크를 단다. 그룹 기억에 남이 남긴 표시나 지운 대화의 표시는 종류와 때만 보인다. 대화 화면이 그리지 않는 지난 대화는
 * 그 표시의 실행 기록 화면으로 연다. 대화가 요청자의 것이면 그 안의 실행도 요청자의 것이다.
 */
@Component
@RequiredArgsConstructor
public class MemoryProvenanceLinks {

    private final ConversationRefs conversations;


    /** 기억 번호별 출처 표시다. 표시가 없는 기억은 맵에 없다. */
    public Map<Long, List<ProvenanceLink>> of(CurrentUser user, Collection<Memory> memories) {
        List<Long> conversationIds = memories.stream()
            .flatMap(memory -> memory.provenance().marks().stream())
            .map(Mark::conversationId)
            .filter(Objects::nonNull)
            .distinct()
            .toList();
        Map<Long, ConversationRef> openable = conversationIds.isEmpty() ? Map.of() : conversations.openableBy(user.id(), conversationIds);
        Map<Long, List<ProvenanceLink>> result = new HashMap<>();
        for (Memory memory : memories) {
            if (!memory.provenance().isEmpty()) {
                result.put(memory.id(), memory.provenance().marks().stream().map(mark -> link(mark, mark.conversationId() == null ? null : openable.get(mark.conversationId()))).toList());
            }
        }
        return result;
    }


    /** 링크를 풀지 않은 표시다. 한 줄만 돌려주는 응답이 쓴다. */
    public static List<ProvenanceLink> unlinked(Memory memory) {
        return memory.provenance().marks().stream().map(mark -> link(mark, null)).toList();
    }


    private static ProvenanceLink link(Mark mark, ConversationRef ref) {
        if (ref == null) {
            return new ProvenanceLink(mark.kind(), mark.at(), null, null);
        }
        return new ProvenanceLink(mark.kind(), mark.at(), ref.chatId(), ref.chatId() == null ? mark.executionId() : null);
    }
}
