package com.bifos.assistant.followup.application;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.followup.infra.FollowUpRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 에이전트가 낸 제안을 어느 대화에 둘지와, 상한과 거절 쿨다운을 무엇으로 셀지 정한다(docs/features/chat/history-removal/design.md 의
 * 「살펴보기 제안의 자리(PR1)」).
 *
 * <p>살펴보기 실행(점검 종류 대화의 실행)이 낸 제안은 그 사용자의 기본 대화에 둔다. 점검 자리에 두면 정리 작업이 자리를 지울 때 받아들이지 않은
 * 제안을 함께 지워 제안 카드가 곧 사라지기 때문이다. 이때 세는 열쇠는 제안을 낸 실행의 에이전트다. 사람 대화의 제안은 그 대화에 두고 그 대화로
 * 센다.
 */
@Component
@RequiredArgsConstructor
public class ProposalHomes {

    /** 살펴보기 제안의 상한을 셀 때 보는 기간이다. 받아들이지 않은 제안이 지금 화면에서 빠지는 기간과 같다. */
    static final Duration CHECK_PROPOSAL_WINDOW = Duration.ofDays(7);

    private final ConversationAccess conversations;
    private final RoomConversations rooms;
    private final AgentExecutionRepository executions;
    private final FollowUpRepository followUps;


    /**
     * 제안을 둘 곳이다.
     *
     * @param conversationId 제안을 낸 실행의 대화
     * @param executionId 제안을 낸 실행
     * @return 기본 대화가 없고 만들 수도 없는 사용자의 살펴보기 제안이면 비어 있다
     */
    public Optional<ProposalHome> of(Long userId, Long conversationId, Long executionId) {
        if (!conversations.isCheck(conversationId)) {
            return Optional.of(new ProposalHome(conversationId, null));
        }
        Long agentId = executions.findById(executionId).map(AgentExecution::agentId).orElse(null);
        if (agentId == null) {
            return Optional.empty();
        }
        return rooms.findOrCreateOf(userId).map(room -> new ProposalHome(room.id(), agentId));
    }


    /** 같은 제목을 {@code after} 뒤에 거절했는가. 살펴보기 제안은 같은 에이전트의 살펴보기 제안에서, 아니면 그 대화에서 찾는다. */
    public boolean declinedBefore(Long userId, ProposalHome home, String titleKey, Instant after) {
        return home.fromCheck()
            ? followUps.existsClosedOfCheckAgent(userId, home.checkAgentId(), titleKey, FollowUpStatus.REJECTED, after)
            : followUps.existsByConversationIdAndTitleKeyAndStatusAndClosedAtAfter(
                home.conversationId(), titleKey, FollowUpStatus.REJECTED, after);
    }


    /** 받아들이기를 기다리는 제안 수. 보통 대화는 그 대화의 모든 열린 제안, 살펴보기 제안은 같은 에이전트의 최근 7일 제안을 센다. */
    public long openCount(CurrentUser owner, ProposalHome home, Instant now) {
        if (home.fromCheck()) {
            return followUps.countOfCheckAgent(
                owner.id(), home.checkAgentId(), FollowUpStatus.PROPOSED, now.minus(CHECK_PROPOSAL_WINDOW));
        }
        conversations.requireOwn(owner, home.conversationId());
        return followUps.countByConversationIdAndStatus(home.conversationId(), FollowUpStatus.PROPOSED);
    }


    /**
     * @param conversationId 제안 줄에 적을 대화
     * @param checkAgentId 살펴보기 제안이면 셀 에이전트, 사람 대화의 제안이면 null
     */
    public record ProposalHome(Long conversationId, Long checkAgentId) {

        public boolean fromCheck() {
            return checkAgentId != null;
        }
    }
}
