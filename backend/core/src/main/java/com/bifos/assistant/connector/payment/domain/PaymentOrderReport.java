package com.bifos.assistant.connector.payment.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * 비서가 결제 내역과 주문 내역을 읽어 보고한 주문 후보다. 글은 모델이 화면에서 읽은 값이다.
 *
 * @param readable 읽을 내역을 모두 읽었는가. 하나라도 읽지 못했으면 거짓이다
 */
public record PaymentOrderReport(boolean readable, List<Line> orders, Boolean ordersReadable, Boolean paymentsReadable) {
    public PaymentOrderReport(boolean readable, List<Line> orders) {
        this(readable, orders, null, null);
    }


    public PaymentOrderReport {
        orders = orders == null ? List.of() : List.copyOf(orders);
    }


    /** 주문 내역만 읽으라고 한 보고로 바꾼다. 주문 내역의 읽기 표시가 있으면 그 값이 {@code readable} 이고, 없으면 그대로다. */
    public PaymentOrderReport ordersOnly() {
        return ordersReadable == null ? this : new PaymentOrderReport(ordersReadable, orders);
    }


    /** 시각 없이 날짜만 온 줄 가운데 그날이거나 그 뒤인 것이 있는가. 시각을 되물을지 정할 때만 쓴다. 전날의 줄은 시각을 알아도 앞뒤가 정해지지 않아 묻지 않는다. */
    public boolean dateOnlySince(LocalDate day) {
        return orders.stream().anyMatch(line -> line.orderedAt() == null && line.orderedOn() != null && !line.orderedOn().isBefore(day));
    }


    /** 내역의 출처다. */
    public enum Source {
        PAYMENTS,
        ORDERS
    }

    /** 줄에서 읽은 금액이 무엇인지다. */
    public enum AmountKind {
        /** 주문 합계다. */
        ORDER_TOTAL,
        /** 결제수단에 청구된 금액이다. */
        CHARGE
    }

    /**
     * 주문 한 줄이다. 시각이 보이면 {@code orderedAt}, 날짜만 보이면 {@code orderedOn} 을 담는다.
     *
     * @param quantity 보이지 않으면 null
     * @param amountKrw 보이지 않으면 null
     * @param amountKind 비서가 밝히지 않았으면 null
     */
    public record Line(String product, Long amountKrw, Integer quantity, Instant orderedAt, LocalDate orderedOn, Source source, String status, String orderKey, List<String> options, AmountKind amountKind) {
        public Line(String product, Long amountKrw, Integer quantity, Instant orderedAt, LocalDate orderedOn, Source source, String status) {
            this(product, amountKrw, quantity, orderedAt, orderedOn, source, status, null, null, null);
        }


        public Line {
            options = options == null ? null : List.copyOf(options);
        }
    }
}
