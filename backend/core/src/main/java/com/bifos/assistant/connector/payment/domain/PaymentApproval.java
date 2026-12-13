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


    public boolean amountMatches(long amountKrw) {
        return amountKrw == chargeKrw || amountKrw == orderTotalKrw;
    }
}
