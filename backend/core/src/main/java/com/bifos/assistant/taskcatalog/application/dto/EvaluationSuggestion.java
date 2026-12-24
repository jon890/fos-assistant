package com.bifos.assistant.taskcatalog.application.dto;

import com.bifos.assistant.proactive.check.application.dto.SuggestedCard;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import java.util.List;

/**
 * 평가 전용 사용자에게 연 비서 제안 실행 한 번의 지금 상태다.
 *
 * @param outcome 끝난 결과. 끝나기 전이거나 실패했으면 null
 * @param conversationId 실행이 도는 점검 자리. 상한을 넘기면 이 대화를 멈춘다
 * @param cards 남긴 카드. 카드 없이 끝났으면 비어 있다
 */
public record EvaluationSuggestion(CheckStatus status, CheckOutcome outcome, Long conversationId, List<SuggestedCard> cards) {

    public EvaluationSuggestion {
        cards = List.copyOf(cards);
    }


    public boolean ended() {
        return status != CheckStatus.RUNNING;
    }


    /** 카드가 있거나 고를 것이 없다고 끝났는가. 결과를 읽지 못한 실행은 고를 것이 없는 것과 나눈다. */
    public boolean answered() {
        return status == CheckStatus.SUCCEEDED && (outcome == CheckOutcome.FINDINGS || outcome == CheckOutcome.NOTHING_NEW);
    }
}
