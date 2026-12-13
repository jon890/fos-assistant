package com.bifos.assistant.connector.payment.domain;

import java.util.List;

/**
 * 비서가 화면에서 읽어 보고한 주문서 요약이다. 보이는 것만 담고 나머지는 null 이다.
 *
 * @param amountKrw 결제할 금액
 */
public record PaymentSheet(String siteName, String product, List<String> options, Integer quantity, Long amountKrw) {

    public PaymentSheet {
        options = options == null ? List.of() : List.copyOf(options);
    }


    public boolean hasProduct() {
        return product != null && !product.isBlank();
    }
}
