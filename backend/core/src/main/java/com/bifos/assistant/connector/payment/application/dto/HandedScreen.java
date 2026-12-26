package com.bifos.assistant.connector.payment.application.dto;

import com.bifos.assistant.connector.offer.domain.LastChoice;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * 사람에게 넘긴 화면 하나다.
 *
 * @param at 처음 넘긴 때
 * @param returnedAt 마지막으로 돌려받은 때. 아직 돌려받지 않았으면 null 이다
 * @param stopped 사용자가 그만둔 결제의 화면인가
 */
public record HandedScreen(Instant at, Instant returnedAt, boolean stopped) {
    /** 승인보다 나중에 돌려받았는가. 같은 때면 어느 쪽이 먼저인지 모르고, 승인 시각을 모르면 앞선 승인일 수 있어 나중으로 본다. */
    public boolean returnedSince(Instant approvedAt) {
        return returnedAt != null && (approvedAt == null || !approvedAt.isAfter(returnedAt));
    }


    /** 사람이 이 화면을 넘겨받은 동안인가. 내역의 시각은 분까지만 보일 수 있어 넘긴 분도 넣는다. */
    public boolean covers(Instant time) {
        return !time.isBefore(at.truncatedTo(ChronoUnit.MINUTES)) && (returnedAt == null || !time.isAfter(returnedAt));
    }


    /**
     * 돌려받은 주문서에서 사람이 이미 결제했을 수 있어 그 카드로 보내면 안 되는가. 앞선 결제는 카드를 만들 때 한 번만 알리므로, 카드를 만든 뒤에 돌려받았으면 언제 고르거나 금액을
     * 수락했든 막는다. 사용자가 그만둔 결제만 마지막 승인과 견준다. 할 일을 끝냄으로 닫은 것은 결제를 마쳤다는 뜻일 수 있다.
     *
     * @param cardCreatedAt 그 카드를 만든 때
     */
    public boolean mayHavePaid(LastChoice choice, Instant cardCreatedAt) {
        return returnedSince(choice.approvedAt()) || !stopped && returnedSince(cardCreatedAt);
    }
}
