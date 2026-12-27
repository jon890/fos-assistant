package com.bifos.assistant.followup.application;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.followup.application.dto.ProposalHome;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.followup.infra.repository.FollowUpRepository;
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


    /**
     * 같은 제목의 열린 줄이 새 제안을 막는가. 만료돼 화면에서 빠진 제안은 막지 않게 열린 줄에서 뺀다. 트랜잭션 안에서 부른다.
     *
     * <p>줄이 있을 때만 잠가 다시 읽는다. 그 사이 화면에서 받아들인 줄을 옛 값으로 덮지 않고(rule-68), 없는 제목의 빈 자리를 잠그지 않는다.
     */
    public boolean titleTaken(Long userId, String titleKey, Instant now) {
        if (!followUps.existsByUserIdAndTitleKeyAndOpenMarker(userId, titleKey, FollowUp.OPEN_MARKER)) {
            return false;
        }
        FollowUp sameTitle = followUps.findForUpdateByUserIdAndTitleKeyAndOpenMarker(userId, titleKey, FollowUp.OPEN_MARKER).orElse(null);
        if (sameTitle == null) {
            return false;
        }
        if (!sameTitle.expiredAt(now)) {
            return true;
        }
        sameTitle.releaseExpired(now);
        followUps.saveAndFlush(sameTitle);
        return false;
    }


    /** 보통 대화의 제안이면 그 대화가 요청자의 것이고 지워지지 않았는지 본다. 살펴보기 제안은 {@link #of} 가 찾은 기본 대화에 둔다. */
    public void requireOwn(CurrentUser owner, ProposalHome home) {
        if (!home.fromCheck()) {
            conversations.requireOwn(owner, home.conversationId());
        }
    }


    /** 받아들이기를 기다리는 제안 수. 보통 대화는 그 대화의 실행이 낸 열린 제안만, 살펴보기 제안은 같은 에이전트의 최근 7일 제안을 센다. 만료된 제안은 세지 않는다. */
    public long openCount(CurrentUser owner, ProposalHome home, Instant now) {
        if (home.fromCheck()) {
            return followUps.countOfCheckAgent(
                owner.id(), home.checkAgentId(), FollowUpStatus.PROPOSED, now.minus(CHECK_PROPOSAL_WINDOW), now);
        }
        return followUps.countProposedInConversation(home.conversationId(), FollowUpStatus.PROPOSED, now);
    }

}
