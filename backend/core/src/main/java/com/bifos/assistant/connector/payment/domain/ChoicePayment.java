package com.bifos.assistant.connector.payment.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 결제 묶음이 봉인하는 전송 기록이다. 재시도나 다시 고르기가 앞선 금액을 지우지 않는다. */
public record ChoicePayment(List<Attempt> attempts) {
    public ChoicePayment {
        attempts = List.copyOf(attempts);
        if (attempts.isEmpty()) {
            throw new IllegalArgumentException("empty payment");
        }
    }


    /** @param viewedAt 새로 고르는 동안 사람이 이 시도의 결제 화면을 마지막으로 연 때. 열지 않았으면 null 이다 */
    public record Attempt(UUID id, UUID offerId, long revision, Instant sentAt, String product, String store, List<String> options,
        int quantity, long pointsKrw, String card, String destination, long orderTotalKrw, long chargeKrw, Instant viewedAt) {
        public Attempt {
            options = List.copyOf(options);
        }


        public Attempt(UUID id, UUID offerId, long revision, Instant sentAt, String product, String store, List<String> options, int quantity, long pointsKrw,
            String card, String destination, long orderTotalKrw, long chargeKrw) {
            this(id, offerId, revision, sentAt, product, store, options, quantity, pointsKrw, card, destination, orderTotalKrw, chargeKrw, null);
        }


        /** 이 시도로 사람이 맡긴 주문값이다. 금액 상한 검사에 쓴다. */
        public PaymentApproval approval() {
            return new PaymentApproval(product, options, quantity, chargeKrw, orderTotalKrw);
        }


        /** 같은 주문의 다른 금액이다. 이미 들어간 주문을 찾는 대조에 쓴다. */
        public Attempt at(long orderTotal, long charge) {
            return new Attempt(id, offerId, revision, sentAt, product, store, options, quantity, Math.min(pointsKrw, orderTotal), card, destination, orderTotal, charge, viewedAt);
        }


        private Attempt viewed(Instant at) {
            return new Attempt(id, offerId, revision, sentAt, product, store, options, quantity, pointsKrw, card, destination, orderTotalKrw, chargeKrw, at);
        }


        public PaymentSheet sheet() {
            return new PaymentSheet(store, product, options, quantity, orderTotalKrw);
        }
    }


    public Attempt current() {
        return attempts.getLast();
    }


    /** 새로 고르는 동안 사람이 지금 시도의 결제 화면을 열었다. */
    ChoicePayment viewed(Instant at) {
        var all = new ArrayList<>(attempts);
        all.set(all.size() - 1, current().viewed(at));
        return new ChoicePayment(all);
    }


    public ChoicePayment append(Attempt next) {
        var all = new ArrayList<>(attempts);
        all.add(next);
        return new ChoicePayment(all);
    }
}
