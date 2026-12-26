package com.bifos.assistant.connector.payment.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * 내역의 주문이 이번 결제가 맞는지 사용자에게 물은 기록이다. 결제 하나의 상태에 들어 있어 다른 구매에는 쓰이지 않는다.
 *
 * @param askedCard 물을 때 열려 있던 결제 카드의 줄 번호. 그 카드가 열려 있을 때만 답을 받는다. 답을 기다리지 않으면 null
 * @param askedAt 물은 시각. 답을 기다리지 않으면 null
 * @param asked 이번에 물은 줄
 * @param others 사용자가 다른 주문이라고 답한 줄 가운데 금액과 시각이 모두 보인 것. 그 결제의 내역 확인마다 뺀다
 * @param once 다른 주문이라고 답했지만 금액이나 시각이 보이지 않은 줄. 답을 받고 바로 이어 가는 확인과 질문에서만 뺀다
 * @param answered 다른 주문이라는 답을 받은 적이 있는가
 */
public record OrderAnswers(Long askedCard, Instant askedAt, List<Seen> asked, List<Seen> others, List<Seen> once, boolean answered) {


    public static final OrderAnswers NONE = new OrderAnswers(null, null, List.of(), List.of(), List.of(), false);

    public OrderAnswers {
        asked = asked == null ? List.of() : List.copyOf(asked);
        others = others == null ? List.of() : List.copyOf(others);
        once = once == null ? List.of() : List.copyOf(once);
    }


    OrderAnswers asking(Long card, List<PaymentOrderReport.Line> lines, Instant now) {
        return new OrderAnswers(card, now, lines.stream().map(Seen::of).toList(), others, once, answered);
    }


    OrderAnswers differentOrders() {
        return new OrderAnswers(null, null, List.of(), Stream.concat(others.stream(), asked.stream().filter(Seen::identified)).toList(),
            Stream.concat(once.stream(), asked.stream().filter(line -> !line.identified())).toList(), true);
    }


    /** 물은 카드에서 벗어났다. 늦게 온 답이 다음 카드에 쓰이지 않게 질문을 비운다. */
    OrderAnswers closed() {
        return askedAt == null ? this : new OrderAnswers(null, null, List.of(), others, once, answered);
    }


    /** 답을 받고 이어 가던 확인이 끝났다. 묻고 있는 동안에는 아직 끝나지 않았다. */
    OrderAnswers checked() {
        return once.isEmpty() || askedAt != null ? this : new OrderAnswers(askedCard, askedAt, asked, others, List.of(), answered);
    }


    /** 다른 주문이라고 답한 줄을 하나에 한 번씩 뺀다. 같게 보이는 줄이 새로 하나 더 생겼으면 그 줄은 남는다. */
    public PaymentOrderReport without(PaymentOrderReport report) {
        if (others.isEmpty() && once.isEmpty()) {
            return report;
        }
        List<Seen> left = new ArrayList<>(others);
        left.addAll(once);
        List<PaymentOrderReport.Line> lines = report.orders().stream().filter(line -> !left.remove(Seen.of(line))).toList();
        return new PaymentOrderReport(report.readable(), lines, report.ordersReadable(), report.paymentsReadable());
    }


    /** 내역 줄에서 보인 금액과 시각이다. 시각이 보이면 {@code at}, 날짜만 보이면 {@code on} 이다. 보이지 않은 값은 null 이다. */
    public record Seen(Long amountKrw, Instant at, LocalDate on) {

        static Seen of(PaymentOrderReport.Line line) {
            return new Seen(line.amountKrw(), line.orderedAt(), line.orderedAt() == null ? line.orderedOn() : null);
        }


        /** 금액과 시각이 모두 보였는가. 하나라도 보이지 않으면 나중에 본 줄이 같은 주문인지 알 수 없다. */
        boolean identified() {
            return amountKrw != null && (at != null || on != null);
        }
    }
}
