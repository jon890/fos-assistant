package com.bifos.assistant.followup.application;

import com.bifos.assistant.chat.purge.application.port.ConversationSuggestionPurge;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.followup.infra.repository.FollowUpRepository;
import com.bifos.assistant.followup.infra.FollowUpStartDetails;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 지운 대화에서 나온 제안을 지운다(ADR-20261101 / proactive-suggestion). 받아들이지 않았거나 거절한 제안 줄은 본문과 함께 지운다. 받아들여
 * 할 일이 된 줄은 사용자의 할 일이라 남기고 제안 본문만 비운다. 살펴보기의 제안은 중복 열쇠로, 대화 중 비서가 스스로 낸 제안은 본문의 카드 글로 안다. 제안이 아닌 줄(사람이 더했거나
 * 시킨 할 일, 예약 작업의 시작 글이 붙은 할 일)은 건드리지 않는다.
 */
@Component
@RequiredArgsConstructor
class FollowUpSuggestionPurge implements ConversationSuggestionPurge {

    private final FollowUpRepository followUps;
    private final FollowUpStartDetails details;


    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int eraseSuggestions(Long conversationId) {
        List<FollowUp> rows = followUps.findSuggestionCandidates(conversationId).stream().filter(this::suggestion).toList();
        for (FollowUp row : rows) {
            if (unaccepted(row)) {
                followUps.delete(row);
            } else {
                row.clearDetail();
            }
        }
        followUps.flush();
        return rows.size();
    }


    /**
     * 비서가 낸 제안에서 온 줄인가. 받아들이기 전의 줄에는 제안만 본문이 있다. 받아들인 줄은 예약 작업의 시작 글도 본문에 있어 풀어서 가린다. 풀지 못한 본문은 어느 쪽인지 알 수 없고
     * 시작할 수도 없어, 지운 대화의 글이 남지 않게 비운다.
     */
    private boolean suggestion(FollowUp row) {
        return row.dedupeKey() != null || unaccepted(row)
            || details.read(row).map(detail -> detail.proposal() != null).orElse(true);
    }


    private static boolean unaccepted(FollowUp row) {
        return row.status() == FollowUpStatus.PROPOSED || row.status() == FollowUpStatus.REJECTED;
    }
}
