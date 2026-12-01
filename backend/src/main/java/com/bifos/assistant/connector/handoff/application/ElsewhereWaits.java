package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.turn.application.OwnConversations;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.application.dto.ElsewhereWaiting;
import com.bifos.assistant.connector.handoff.domain.WaitingRow;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 기본 대화의 맡긴 일 카드 응답에 붙일, 다른 대화에서 사람을 기다리는 승인과 넘기기의 수다. 자리와 셈은
 * {@code docs/features/single-chat-ui/design.md} 의 「위 막대 한 줄(PR1)」 이 갖는다.
 *
 * <p>승인 줄의 대화를 바꾸지 않는다. 승인 결과와 대화 허락, 이어 가기가 모두 승인 줄의 대화를 보기 때문이다(그 설계의 DECISION9). 지운 대화의 줄은 눌러도
 * 갈 곳이 없어 뺀다.
 */
@Service
@RequiredArgsConstructor
public class ElsewhereWaits {

    /** 사람의 답을 기다리는 승인 줄의 상태다. 주인이 확인한 {@code UNKNOWN} 은 빼고 센다. */
    static final Set<ActionStatus> WAITING = EnumSet.of(ActionStatus.PENDING, ActionStatus.UNKNOWN);

    private final ConnectorHandoffRepository actions;
    private final OwnConversations conversations;


    /** 물은 대화가 기본 대화가 아니면 비어 있다. 물은 대화가 주인의 것인지는 부르는 쪽이 이미 확인했다. */
    @Transactional(readOnly = true)
    public List<ElsewhereWaiting> of(CurrentUser user, Conversation asked) {
        if (asked.purpose() != ConversationPurpose.ROOM) {
            return List.of();
        }
        Map<Long, int[]> counts = new HashMap<>();
        for (WaitingRow row : actions.findWaitingElsewhere(user.id(), asked.id(), WAITING)) {
            // 주인이 확인한 결과를 모르는 줄은 넘기기 때문에 읽혔어도 승인으로 세지 않는다.
            boolean approval = row.status() != null && WAITING.contains(row.status()) && row.acknowledgedAt() == null;
            boolean handoff = row.openHandoff() && row.need() != HandoffNeed.LOGIN;
            if (approval || handoff) {
                int[] count = counts.computeIfAbsent(row.conversationId(), id -> new int[2]);
                count[0] += approval ? 1 : 0;
                count[1] += handoff ? 1 : 0;
            }
        }
        return conversations.activeOf(user, counts.keySet()).values().stream()
            .filter(conversation -> conversation.purpose() != ConversationPurpose.ROOM)
            .sorted(Comparator.comparing(Conversation::updatedAt).thenComparing(Conversation::id).reversed())
            .map(conversation -> {
                int[] count = counts.get(conversation.id());
                return new ElsewhereWaiting(conversation.publicId(), conversation.title(), count[0], count[1]);
            })
            .toList();
    }
}
