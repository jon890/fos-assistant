package com.bifos.assistant.connector.payment.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * 내역의 주문이 이번 결제가 맞는지 사용자에게 물은 기록이다. 결제 하나의 상태에 들어 있어 다른 구매에는 쓰이지 않는다.
 *
 * @param askedAt 물은 시각. 답을 기다리지 않으면 null
 * @param asked 이번에 물은 줄
 * @param others 사용자가 다른 주문이라고 답한 줄. 다음 내역 확인에서 뺀다
 */
public record OrderAnswers(Instant askedAt, List<Seen> asked, List<Seen> others) {


    public static final OrderAnswers NONE = new OrderAnswers(null, List.of(), List.of());

    public OrderAnswers {
        asked = asked == null ? List.of() : List.copyOf(asked);
        others = others == null ? List.of() : List.copyOf(others);
    }


    /** 금액과 시각이 모두 보인 줄만 남긴다. 하나라도 보이지 않으면 다음에 같은 줄인지 알 수 없어 다시 묻는다. */
    OrderAnswers asking(List<PaymentOrderReport.Line> lines, Instant now) {
        return new OrderAnswers(now, lines.stream().flatMap(line -> Seen.of(line).stream()).toList(), others);
    }


    OrderAnswers differentOrders() {
        return new OrderAnswers(null, List.of(), Stream.concat(others.stream(), asked.stream()).toList());
    }


    /** 다른 주문이라고 답한 줄을 하나에 한 번씩 뺀다. 금액과 시각이 같은 줄이 새로 하나 더 생겼으면 그 줄은 남는다. */
    public PaymentOrderReport without(PaymentOrderReport report) {
        if (others.isEmpty()) {
            return report;
        }
        List<Seen> left = new ArrayList<>(others);
        List<PaymentOrderReport.Line> lines = report.orders().stream().filter(line -> !Seen.of(line).map(left::remove).orElse(false)).toList();
        return new PaymentOrderReport(report.readable(), lines, report.ordersReadable(), report.paymentsReadable());
    }


    /** 내역 줄에서 보인 금액과 시각이다. 시각이 보이면 {@code at}, 날짜만 보이면 {@code on} 이다. */
    public record Seen(long amountKrw, Instant at, LocalDate on) {

        static Optional<Seen> of(PaymentOrderReport.Line line) {
            return line.amountKrw() == null || line.orderedAt() == null && line.orderedOn() == null ? Optional.empty()
                : Optional.of(new Seen(line.amountKrw(), line.orderedAt(), line.orderedAt() == null ? line.orderedOn() : null));
        }
    }
}
