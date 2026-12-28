package com.bifos.assistant.connector.offer.application.dto;

import com.bifos.assistant.connector.offer.domain.LastChoice;
import java.time.Instant;

/**
 * 지금 카드보다 앞서 사람이 고른 선택이다.
 *
 * @param checkedAt 그 선택에서 넘긴 화면을 이때 시작한 주문 내역 확인으로 보았다. 확인한 적이 없으면 null 이다
 * @param checkedPrice 그 확인에서 찾은 금액. 확인한 적이 없으면 null 이다
 * @param answered 넘겨받은 화면에서 결제했는지 사용자에게 묻고 답도 받았는가
 * @param absent 그 확인에서 이 주문이 없는 것으로 정해졌는가. 읽지 못했거나 가리지 못했으면 거짓이다
 */
public record EarlierChoice(LastChoice choice, Instant checkedAt, LastChoice.Price checkedPrice, boolean answered, boolean absent) {

    /** 그때 돌려받은 화면까지 이 금액으로 확인했는가. 다른 금액으로 직접 결제했을 수 있어 금액이 다르면 확인하지 않은 것이다. 사용자의 답도 받았으면 금액을 가리지 않는다. 읽은 주문을 질문에 다 적지 못한 확인은 사용자가 보지 못한 주문이 남아 세지 않는다. */
    public boolean checked(Instant returnedAt, LastChoice.Price price) {
        return checkedAt != null && returnedAt != null && checkedAt.isAfter(returnedAt) && !partlyAsked() && (answered || price.equals(checkedPrice));
    }


    private boolean partlyAsked() {
        return choice.orderCheck() != null && choice.orderCheck().partial();
    }


    /** 그때 돌려받은 화면에서 결제하지 않은 것이 정해졌는가. */
    public boolean ruledOut(Instant returnedAt) {
        return absent && checkedAt != null && returnedAt != null && checkedAt.isAfter(returnedAt);
    }
}
