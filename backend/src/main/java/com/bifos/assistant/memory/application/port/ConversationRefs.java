package com.bifos.assistant.memory.application.port;

import com.bifos.assistant.memory.application.dto.ConversationRef;
import java.util.Collection;
import java.util.Map;

/**
 * 출처 표시의 대화 번호를 요청자가 열 수 있는 대화로 바꾸는 port 다(memory-capture-rules 설계 「출처 표시」). 대화는 {@code chat} 이 갖고
 * {@code chat} 은 {@code memory} 보다 위층이라 {@code chat} 이 구현한다.
 */
public interface ConversationRefs {

    /**
     * 그 사용자가 주인이고 지우지 않았으며 사용자에게 보이는 대화만 번호별로 낸다. 남의 대화, 지운 대화, 점검 자리, 없는 대화는 맵에 없다.
     */
    Map<Long, ConversationRef> openableBy(Long userId, Collection<Long> conversationIds);
}
