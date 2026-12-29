package com.bifos.assistant.connector.offer.application.dto;

import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.Order;
import java.time.Instant;

/**
 * 지금 카드보다 앞서 사람이 고른 선택이다.
 *
 * @param order 그때 승인한 주문. 금액은 내역에서 찾을 금액이라 승인한 금액보다 내렸을 수 있다
 * @param checkedAt 그 선택에서 넘긴 화면을 이때 시작한 주문 내역 확인으로 보았다. 확인한 적이 없으면 null 이다
 * @param checkedPrice 그 확인에서 찾은 금액. 확인한 적이 없거나 합계를 모르고 보낸 결제를 확인했으면 null 이다
 * @param answered 넘겨받은 화면에서 결제했는지 사용자에게 묻고 답도 받았는가
 * @param absent 그 확인에서 이 주문이 없는 것으로 정해졌는가. 읽지 못했거나 가리지 못했으면 거짓이다
 */
public record EarlierChoice(LastChoice choice, Order order, Instant checkedAt, LastChoice.Price checkedPrice, boolean answered, boolean absent) {

    /** 그때 돌려받은 화면까지 이 금액으로 확인했는가. 다른 금액으로 직접 결제했을 수 있어 금액이 다르면 확인하지 않은 것이다. 사용자의 답도 받았으면 금액을 가리지 않는다. */
    public boolean checked(Instant returnedAt, LastChoice.Price price) {
        return checkedAt != null && returnedAt != null && checkedAt.isAfter(returnedAt) && (answered || price.equals(checkedPrice));
    }


    /** 그 확인에서 읽은 주문이 이번 주문인지 가리지 못해 사용자에게 묻게 했는가. */
    public boolean maybeOrdered() {
        return checkedAt != null && choice.orderCheck() != null && choice.orderCheck().maybeOrdered();
    }


    public EarlierChoice withAnswer() {
        return new EarlierChoice(choice, order, checkedAt, checkedPrice, true, absent);
    }


    /** 그때 돌려받은 화면에서 결제하지 않은 것이 정해졌는가. */
    public boolean ruledOut(Instant returnedAt) {
        return absent && checkedAt != null && returnedAt != null && checkedAt.isAfter(returnedAt);
    }
}
