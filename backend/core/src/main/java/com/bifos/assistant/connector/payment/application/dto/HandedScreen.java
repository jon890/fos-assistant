package com.bifos.assistant.connector.payment.application.dto;

import com.bifos.assistant.connector.offer.domain.LastChoice;
import java.time.Instant;

/**
 * 사람에게 넘긴 화면 하나다.
 *
 * @param at 처음 넘긴 때
 * @param returnedAt 마지막으로 돌려받은 때. 아직 돌려받지 않았으면 null 이다
 * @param closedByUser 사용자가 끝냄이나 그만둠으로 닫은 결제의 화면인가
 */
public record HandedScreen(Instant at, Instant returnedAt, boolean closedByUser) {
    /** 승인보다 나중에 돌려받았는가. 같은 때면 어느 쪽이 먼저인지 모르고, 승인 시각을 모르면 앞선 승인일 수 있어 나중으로 본다. */
    public boolean returnedSince(Instant approvedAt) {
        return returnedAt != null && (approvedAt == null || !approvedAt.isAfter(returnedAt));
    }


    /**
     * 돌려받은 주문서에서 사람이 이미 결제했을 수 있어 그 선택으로 보내면 안 되는가. 오른 금액의 수락은 금액에 대한 승인일 뿐이라, 사용자가 닫지 않은 결제는 수락과 상관없이 마지막
     * 선택을 누른 때와 견준다.
     */
    public boolean mayHavePaid(LastChoice choice) {
        return returnedSince(choice.approvedAt()) || !closedByUser && returnedSince(choice.chosenAt());
    }
}
