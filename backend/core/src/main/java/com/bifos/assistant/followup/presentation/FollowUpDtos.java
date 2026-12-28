package com.bifos.assistant.followup.presentation;

import com.bifos.assistant.followup.application.dto.ChatStart;
import com.bifos.assistant.followup.application.dto.ConfirmCard;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.application.dto.FollowUpStart;
import com.bifos.assistant.shared.contract.common.FollowUpChatStartView;
import com.bifos.assistant.shared.contract.common.FollowUpConfirmState;
import com.bifos.assistant.shared.contract.common.FollowUpConfirmView;
import com.bifos.assistant.shared.contract.common.FollowUpStartOutcome;
import com.bifos.assistant.shared.contract.common.FollowUpStartView;
import com.bifos.assistant.shared.contract.common.FollowUpStatusView;
import com.bifos.assistant.shared.contract.common.FollowUpProposalView;
import com.bifos.assistant.shared.contract.common.FollowUpView;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 할 일 경로의 요청과 응답 모양이다. 계약은 {@code docs/features/proactive/attention/flow.md} 의 「API(할 일)」 가 갖는다.
 *
 * <p>시각과 UUID 는 글로 받아 컨트롤러가 읽는다. 본문의 Jackson 변환 오류는 400 이 아니라 500 으로 끝나기 때문이다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class FollowUpDtos {

    /**
     * @param dueAt 시간대가 붙은 ISO-8601 시각. 없으면 기한이 없다
     * @param waiting null 이면 거짓이다
     * @param conversationId 연결할 대화의 공개 식별자. 없으면 연결하지 않는다
     */
    public record CreateFollowUpRequest(String title, String dueAt, Boolean waiting, String conversationId) {

        /** 제목을 빼고 낸다. 제목을 로그에 남기지 않는다. */
        @Override
        public String toString() {
            return "CreateFollowUpRequest[dueAt=" + dueAt + ", waiting=" + waiting + ", conversationId="
                + conversationId + "]";
        }
    }

    /** @param proposal 화면이 제안 카드로 보이던 것을 눌렀으면 참, 챙기는 할 일이면 거짓이다 */
    public record StartFollowUpRequest(Boolean proposal) {
    }

    /**
     * @param proposal 화면이 제안 카드로 보이던 것을 눌렀으면 참, 챙기는 할 일이면 거짓이다
     * @param direction 사용자가 적은 다른 방향
     */
    public record RedirectFollowUpRequest(Boolean proposal, String direction) {

        /** 적은 글을 빼고 낸다. 로그에 남기지 않는다. */
        @Override
        public String toString() {
            return "RedirectFollowUpRequest[proposal=" + proposal + "]";
        }
    }


    /** @param running 진행 중인 할 일마다 그 일이 도는 대화 */
    static FollowUpView from(FollowUpSnapshot snapshot, Map<UUID, UUID> running) {
        FollowUpStatusView status = switch (snapshot.status()) {
            case PROPOSED -> FollowUpStatusView.PROPOSED;
            case OPEN -> FollowUpStatusView.OPEN;
            case DONE -> FollowUpStatusView.DONE;
            case DROPPED -> FollowUpStatusView.DROPPED;
            case REJECTED -> FollowUpStatusView.REJECTED;
        };
        return new FollowUpView(snapshot.publicId(), snapshot.title(), status, snapshot.dueAt(),
            snapshot.waiting(), snapshot.conversationPublicId(), snapshot.proposed(),
            snapshot.createdAt(), snapshot.acceptedAt(), snapshot.closedAt(), snapshot.paymentResumable(), snapshot.paymentWorkEnded(), snapshot.paymentWorkWaiting(),
            snapshot.startText(), snapshot.proposal() == null
                ? null
                : new FollowUpProposalView(snapshot.proposal().reason(), snapshot.proposal().source(), snapshot.proposal().offer()),
            running.get(snapshot.publicId()));
    }


    static FollowUpStartView from(FollowUpStart start) {
        return new FollowUpStartView(
            start.started() ? FollowUpStartOutcome.STARTED : FollowUpStartOutcome.ALREADY_STARTED, start.conversationId());
    }


    static FollowUpChatStartView from(ChatStart start) {
        return new FollowUpChatStartView(start.followUpId(), start.answerExecutionId(), start.title());
    }


    static FollowUpConfirmView from(ConfirmCard card) {
        FollowUpConfirmState state = switch (card.state()) {
            case ASK -> FollowUpConfirmState.ASK;
            case KEPT -> FollowUpConfirmState.KEPT;
            case DONE -> FollowUpConfirmState.DONE;
            case DROPPED -> FollowUpConfirmState.DROPPED;
            case UNDONE -> FollowUpConfirmState.UNDONE;
            case MISSING -> FollowUpConfirmState.MISSING;
        };
        return new FollowUpConfirmView(card.followUpId(), card.answerExecutionId(), state, card.title(), card.dueAt());
    }
}
