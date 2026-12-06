package com.bifos.assistant.followup.application;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.application.dto.RoomFollowUp;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.application.ExecutionAgentQuery;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 기본 대화가 보일 할 일과 제안이다. 자리는 {@code docs/features/chat/single-chat-ui/design.md} 의 「할 일과 알림의 새 자리(PR1)」 가 갖는다.
 *
 * <p>그 사용자의 열린 할 일과 제안을 모두 주고, 기본 대화의 답이 낸 줄에는 그 답의 실행 번호를 붙인다. 기본 대화가 아닌 대화를 물으면 비어 있다. 보관함
 * 대화의 옆 패널에는 이 절이 없다.
 */
@Service
@RequiredArgsConstructor
public class RoomFollowUps {
    private final FollowUpService followUps;
    private final ConversationAccess conversations;
    private final ExecutionAgentQuery executions;


    /** 주인의 대화가 아니면 다른 대화 경로와 같은 응답이다. */
    @Transactional(readOnly = true)
    public List<RoomFollowUp> list(CurrentUser user, UUID conversationId) {
        Conversation conversation = conversations.requireOwn(user, conversationId);
        if (conversation.purpose() != ConversationPurpose.ROOM) {
            return List.of();
        }
        List<FollowUpSnapshot> rows = followUps.openAndProposedOf(user.id());
        Map<Long, Long> roots = executions.treeRootIdsOf(rows.stream()
            .filter(row -> conversation.id().equals(row.conversationId()))
            .map(FollowUpSnapshot::proposedByExecutionId)
            .toList());
        return rows.stream()
            .map(row -> new RoomFollowUp(row,
                conversation.id().equals(row.conversationId()) && row.proposedByExecutionId() != null
                    ? roots.get(row.proposedByExecutionId())
                    : null))
            .toList();
    }
}
