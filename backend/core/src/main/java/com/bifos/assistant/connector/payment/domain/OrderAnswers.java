package com.bifos.assistant.connector.payment.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 내역의 주문이 이번 결제가 맞는지 사용자에게 물은 기록이다. 결제 하나의 상태에 들어 있어 다른 구매에는 쓰이지 않는다.
 *
 * @param askedCard 물을 때 열려 있던 결제 카드의 줄 번호. 그 카드가 열려 있을 때만 답을 받는다. 답을 기다리지 않으면 null
 * @param askedAt 물은 시각. 답을 기다리지 않으면 null
 * @param asked 이번에 물은 줄
 * @param others 사용자가 다른 주문이라고 답한 줄 가운데 금액과 시각이 모두 보인 것. 그 결제의 내역 확인마다 뺀다
 * @param once 다른 주문이라고 답했지만 금액이 보이지 않거나 시각 없이 날짜만 보인 줄. 답을 받고 바로 이어 가는 확인과 질문에서만 빼고, 그 사이 사람이 결제 화면을 봤으면 빼지 않는다
 * @param answered 다른 주문이라는 답을 받은 적이 있는가
 * @param answerExecutionIds 다른 주문이라는 답을 받아 이 구매를 이어 간 실행 번호
 * @param unanswered 이번 결제일 수 있었고 사용자가 아직 답하지 않은 줄. 비서에게 시각을 되물은 줄, 물은 줄, 한 번에 짚지 못한 줄이다. 다음 보고에서 빠져도 이번 결제가 없다고 보지 않는다
 */
public record OrderAnswers(Long askedCard, Instant askedAt, List<Seen> asked, List<Seen> others, List<Seen> once, boolean answered, List<Seen> unanswered, List<Long> answerExecutionIds) {


    public static final OrderAnswers NONE = new OrderAnswers(null, null, List.of(), List.of(), List.of(), false, List.of(), List.of());

    public OrderAnswers {
        asked = asked == null ? List.of() : List.copyOf(asked);
        others = others == null ? List.of() : List.copyOf(others);
        once = once == null ? List.of() : List.copyOf(once);
        unanswered = unanswered == null ? List.of() : List.copyOf(unanswered);
        answerExecutionIds = answerExecutionIds == null ? List.of() : List.copyOf(answerExecutionIds);
    }


    /** 사용자에게 {@code lines} 를 짚어 물었다. 짚지 못한 줄까지 {@code unclear} 를 모두 기억한다. */
    OrderAnswers asking(Long card, List<PaymentOrderReport.Line> lines, List<PaymentOrderReport.Line> unclear, Instant now, ZoneId zone) {
        return new OrderAnswers(card, now, lines.stream().map(Seen::of).toList(), others, once, answered, remembering(unclear, zone), answerExecutionIds);
    }


    OrderAnswers differentOrders(Long executionId) {
        List<Seen> left = new ArrayList<>(unanswered);
        asked.forEach(left::remove);
        return new OrderAnswers(null, null, List.of(), Stream.concat(others.stream(), asked.stream().filter(Seen::identified)).toList(),
            Stream.concat(once.stream(), asked.stream().filter(line -> !line.identified())).toList(), true, left,
            Stream.concat(answerExecutionIds.stream(), Stream.of(executionId)).distinct().toList());
    }


    /** 비서에게 시각을 되물었다. 앞서 되물은 줄 가운데 이 보고에 없는 것도 이어서 기억한다. */
    OrderAnswers askedTime(List<PaymentOrderReport.Line> lines, ZoneId zone) {
        return new OrderAnswers(askedCard, askedAt, asked, others, once, answered, remembering(lines, zone), answerExecutionIds);
    }


    private List<Seen> remembering(List<PaymentOrderReport.Line> lines, ZoneId zone) {
        return Stream.concat(missingFrom(lines, zone).stream(), lines.stream().map(Seen::of)).toList();
    }


    /**
     * 사용자가 답하지 않은 채 이 보고에서 사라진 줄이다. 줄마다 하나씩 짝짓고 남은 것이다. 똑같은 줄부터 짝지어, 같은 날의 다른 주문이 덜 보이던 줄을 대신하지 않게 한다.
     */
    public List<Seen> missingFrom(List<PaymentOrderReport.Line> lines, ZoneId zone) {
        List<Seen> left = new ArrayList<>(lines.stream().map(Seen::of).toList());
        List<Seen> missing = unpaired(unanswered, left, Seen::equals);
        missing = unpaired(missing, left, (before, now) -> before.on() != null && Objects.equals(before.amountKrw(), now.amountKrw()) && before.sameDay(now, zone));
        // 목록에 없던 금액을 상세에서 채워 왔을 수 있다
        return unpaired(missing, left, (before, now) -> before.amountKrw() == null && before.sameDay(now, zone));
    }


    /** 짝지은 줄은 {@code left} 에서 뺀다. */
    private static List<Seen> unpaired(List<Seen> lines, List<Seen> left, BiPredicate<Seen, Seen> same) {
        List<Seen> missing = new ArrayList<>();
        for (Seen line : lines) {
            left.stream().filter(now -> same.test(line, now)).findFirst().ifPresentOrElse(left::remove, () -> missing.add(line));
        }
        return missing;
    }


    /** 다른 주문이라는 답을 마지막으로 받은 실행이다. 답을 받은 적이 없으면 null 이다. */
    public Long lastAnswer() {
        return answerExecutionIds.isEmpty() ? null : answerExecutionIds.getLast();
    }


    /** 물은 카드에서 벗어났다. 늦게 온 답이 다음 카드에 쓰이지 않게 질문을 비운다. */
    OrderAnswers closed() {
        return askedAt == null ? this : new OrderAnswers(null, null, List.of(), others, once, answered, unanswered, answerExecutionIds);
    }


    /** 이 시도의 내역 확인이 끝났다. 다음 시도는 되물은 줄을 새로 센다. */
    OrderAnswers settled() {
        return unanswered.isEmpty() ? this : new OrderAnswers(askedCard, askedAt, asked, others, once, answered, List.of(), answerExecutionIds);
    }


    /** 답을 받고 이어 가던 확인이 끝났거나 그 사이 사람이 결제 화면을 봤다. 묻고 있는 동안에는 아직 끝나지 않았다. */
    OrderAnswers checked() {
        return once.isEmpty() || askedAt != null ? this : new OrderAnswers(askedCard, askedAt, asked, others, List.of(), answered, unanswered, answerExecutionIds);
    }


    /**
     * 다른 주문이라고 답한 줄을 하나에 한 번씩 뺀다. 같게 보이는 줄이 새로 하나 더 생겼으면 그 줄은 남는다. 줄을 모두 뺀 내역은 줄을 읽은 것이라 비었다고 본 근거를 묻는
     * 대상에서 뺀다. 처음부터 줄이 없던 내역은 그대로 근거가 있어야 한다. 뺀 줄의 수를 함께 남긴다.
     */
    public PaymentOrderReport without(PaymentOrderReport report) {
        if (others.isEmpty() && once.isEmpty()) {
            return report;
        }
        List<Seen> left = new ArrayList<>(others);
        left.addAll(once);
        List<PaymentOrderReport.Line> lines = report.orders().stream().filter(line -> !left.remove(Seen.of(line))).toList();
        Set<PaymentOrderReport.Source> asked = report.asked().stream()
            .filter(source -> report.orders().stream().noneMatch(line -> line.source() == source) || lines.stream().anyMatch(line -> line.source() == source))
            .collect(Collectors.toSet());
        return new PaymentOrderReport(report.readable(), lines, report.ordersReadable(), report.paymentsReadable(), report.emptyHistories(), asked,
            report.orders().size() - lines.size());
    }


    /** 내역 줄에서 보인 금액과 시각이다. 시각이 보이면 {@code at}, 날짜만 보이면 {@code on} 이다. 보이지 않은 값은 null 이다. */
    public record Seen(Long amountKrw, Instant at, LocalDate on) {

        static Seen of(PaymentOrderReport.Line line) {
            return new Seen(line.amountKrw(), line.orderedAt(), line.orderedAt() == null ? line.orderedOn() : null);
        }


        /** 금액과 시각이 모두 보였는가. 날짜만 보였거나 하나라도 보이지 않으면 나중에 본 줄이 같은 주문인지 알 수 없다. */
        boolean identified() {
            return amountKrw != null && at != null;
        }


        private boolean sameDay(Seen other, ZoneId zone) {
            LocalDate day = day(zone);
            return day != null && day.equals(other.day(zone));
        }


        private LocalDate day(ZoneId zone) {
            return at == null ? on : LocalDate.ofInstant(at, zone);
        }
    }
}
