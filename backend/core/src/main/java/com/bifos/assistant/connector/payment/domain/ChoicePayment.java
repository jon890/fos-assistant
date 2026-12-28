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


    /**
     * @param unpaid 이 시도가 결제되지 않은 것을 내역에서 확인했는가. 내역을 새로 읽거나 이번 주문일 수 있는 줄이 나오면 거짓으로 되돌린다
     * @param viewedAt 새로 고르는 동안 사람이 이 시도의 결제 화면을 마지막으로 연 때. 열지 않았으면 null 이다
     */
    public record Attempt(UUID id, UUID offerId, long revision, Instant sentAt, String product, String store, List<String> options,
        int quantity, long pointsKrw, String card, String destination, long orderTotalKrw, long chargeKrw, Boolean unpaid, Instant viewedAt) {
        public Attempt {
            options = List.copyOf(options);
            unpaid = Boolean.TRUE.equals(unpaid);
        }


        /** 결과를 아직 모르는 시도다. */
        public Attempt(UUID id, UUID offerId, long revision, Instant sentAt, String product, String store, List<String> options, int quantity, long pointsKrw,
            String card, String destination, long orderTotalKrw, long chargeKrw) {
            this(id, offerId, revision, sentAt, product, store, options, quantity, pointsKrw, card, destination, orderTotalKrw, chargeKrw, false, null);
        }


        /** 이 시도로 사람이 맡긴 주문값이다. 금액 상한 검사에 쓴다. */
        public PaymentApproval approval() {
            return new PaymentApproval(product, options, quantity, chargeKrw, orderTotalKrw);
        }


        /** 같은 주문의 다른 금액이다. 이미 들어간 주문을 찾는 대조에 쓴다. */
        public Attempt at(long orderTotal, long charge) {
            return new Attempt(id, offerId, revision, sentAt, product, store, options, quantity, Math.min(pointsKrw, orderTotal), card, destination, orderTotal, charge, unpaid, viewedAt);
        }


        /** 이미 들어간 주문을 찾아 그때 낸 것으로 남길 때 쓴다. */
        public Attempt sentAt(Instant found) {
            return new Attempt(id, offerId, revision, found, product, store, options, quantity, pointsKrw, card, destination, orderTotalKrw, chargeKrw, unpaid, viewedAt);
        }


        public Attempt unpaid(boolean seen) {
            return new Attempt(id, offerId, revision, sentAt, product, store, options, quantity, pointsKrw, card, destination, orderTotalKrw, chargeKrw, seen, viewedAt);
        }


        /** 사람이 그 화면에서 결제할 수 있어, 결제되지 않았다고 본 기록도 지운다. */
        private Attempt viewed(Instant at) {
            return new Attempt(id, offerId, revision, sentAt, product, store, options, quantity, pointsKrw, card, destination, orderTotalKrw, chargeKrw, false, at);
        }


        public PaymentSheet sheet() {
            return new PaymentSheet(store, product, options, quantity, orderTotalKrw);
        }
    }


    public Attempt current() {
        return attempts.getLast();
    }


    /** 지금 시도가 결제되지 않은 것을 확인했는지 바꾼다. 앞 시도의 기록은 그대로 둔다. */
    ChoicePayment unpaid(boolean seen) {
        var all = new ArrayList<>(attempts);
        all.set(all.size() - 1, current().unpaid(seen));
        return new ChoicePayment(all);
    }


    /** 새로 고르는 동안 사람이 지금 시도의 결제 화면을 열었다. */
    ChoicePayment viewed(Instant at) {
        var all = new ArrayList<>(attempts);
        all.set(all.size() - 1, current().viewed(at));
        return new ChoicePayment(all);
    }


    /**
     * 완료로 닫을 때 앞 시도들의 결과다. 한 번만 제출했으면 null 이다. 앞 시도마다 결제되지 않은 것을 확인했고 이번에 확인한 결제가 마지막 시도의 것 하나뿐일 때만 결제되지 않았다고 본다.
     *
     * @param onlyCurrent 이번에 확인한 결제가 마지막 시도의 것이고 다른 시도의 것일 수 있는 결제는 보이지 않는가
     */
    public PaymentSettlement.Earlier earlier(boolean onlyCurrent) {
        if (attempts.size() < 2) {
            return null;
        }
        return onlyCurrent && attempts.subList(0, attempts.size() - 1).stream().allMatch(Attempt::unpaid) ? PaymentSettlement.Earlier.UNPAID : PaymentSettlement.Earlier.UNKNOWN;
    }


    /** 내역의 이 줄이 마지막 제출 뒤의 주문인가. 앞선 주문이거나 시각이 보이지 않으면 앞 시도의 주문이 늦게 나타난 것일 수 있다. */
    public boolean currentPaid(PaymentOrderReport.Line line) {
        return line != null && line.latestAt() != null && !line.latestAt().isBefore(current().sentAt());
    }


    public ChoicePayment append(Attempt next) {
        var all = new ArrayList<>(attempts);
        all.add(next);
        return new ChoicePayment(all);
    }
}
