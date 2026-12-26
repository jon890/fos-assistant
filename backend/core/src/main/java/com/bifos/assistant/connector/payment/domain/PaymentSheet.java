package com.bifos.assistant.connector.payment.domain;

import java.util.List;

/**
 * 비서가 화면에서 읽어 보고한 주문서 요약이다. 보이는 것만 담고 나머지는 null 이다.
 *
 * @param options 옵션이 없는 상품이면 빈 목록, 화면에서 보이지 않았으면 null
 * @param amountKrw 결제할 금액
 */
public record PaymentSheet(String siteName, String product, List<String> options, Integer quantity, Long amountKrw) {

    public PaymentSheet {
        options = options == null ? null : List.copyOf(options);
    }


    public boolean hasProduct() {
        return product != null && !product.isBlank();
    }
}
