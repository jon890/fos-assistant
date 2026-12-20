package com.bifos.assistant.connector.payment.domain;

import java.util.List;

/**
 * 사람이 승인한 결제값 가운데 내역 대조에 쓰는 것이다. 승인 줄마다 봉인한 결제 증거에서 만든다.
 *
 * @param chargeKrw 카드로 청구할 금액
 * @param orderTotalKrw 포인트를 뺀 앞의 주문 금액
 */
public record PaymentApproval(String product, List<String> options, int quantity, long chargeKrw, long orderTotalKrw) {

    public PaymentApproval {
        options = options == null ? List.of() : List.copyOf(options);
    }


    /** 결제 단추를 누르기 직전의 대조다. 보인 금액이 청구액이나 주문 금액과 같아야 한다. */
    public boolean amountMatches(long amountKrw) {
        return amountKrw == chargeKrw || amountKrw == orderTotalKrw;
    }


    /** 끝난 결제의 상한 검사다. 할인이나 쿠폰으로 낮아질 수 있으므로 청구액과 주문 금액 가운데 큰 값을 넘지 않았는지만 본다. */
    public boolean withinApproved(long amountKrw) {
        return amountKrw >= 0 && amountKrw <= Math.max(chargeKrw, orderTotalKrw);
    }
}
