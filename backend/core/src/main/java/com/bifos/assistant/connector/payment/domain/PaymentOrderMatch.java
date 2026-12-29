package com.bifos.assistant.connector.payment.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 내역 보고가 이 결제의 주문을 담았는지 정하는 데 서버가 맡는 몫이다. 규칙은 docs/features/connectors/payment-handoff/design.md 의 「내역 대조와 날짜만
 * 보이는 주문」 이 갖는다. 같은 주문인지와 내역이 정말 비었는지는 판정 모델이 정하고, 여기서는 판정 없이 정해지는 경우(읽지 못함, 비교할 대상 없음, 비었다고 본 근거
 * 없음)와 판정에 줄 기대값만 만든다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class PaymentOrderMatch {

    /**
     * 결제를 보낸 때보다 이만큼 넘게 앞선 줄만 다른 주문으로 본다. 내역에 시간대 표시 없이 다른 나라 시각이 적히면 방금 낸 주문도 하루 가까이 앞서 보일 수 있다. 판정
     * 지시문({@code PaymentOrderJudge})이 금액이 맞는 줄을 모르겠다로 두는 하루와 같다.
     */
    private static final Duration EARLIER_MARGIN = Duration.ofDays(1);


    public enum Result {
        FOUND,
        PAYMENT_FOUND,
        NONE,
        AMBIGUOUS,
        UNREADABLE
    }


    /**
     * 판정 모델에 묻지 않고 정해지는 결과다. 빈 값이면 판정 모델에 묻는다.
     *
     * <ul>
     * <li>{@code UNREADABLE}: 읽어야 할 내역을 읽지 못했거나, 인증 묶음에서 승인값을 하나도 열지 못했다. 마지막 선택은 두 내역을 모두 읽지 못했거나 두 읽기 표시가
     * 없거나 {@code readable} 과 어긋난다. 줄이 하나도 없는데 비었다고 본 근거가 없을 때도 같다</li>
     * <li>{@code AMBIGUOUS}: 주문서 묶음에 비교할 상품이 없다(요약 없이 생긴 사람 몫 멈춤)</li>
     * </ul>
     *
     * @param approvals 묶음의 승인 줄마다 연 승인값. 인증 넘기기에서 하나도 열지 못했으면 빈 목록이다
     */
    public static Optional<Result> settled(PaymentFlow flow, List<PaymentApproval> approvals, PaymentOrderReport report) {
        if (flow.kind() == PaymentKind.LAST_CHOICE) {
            if (flow.choice() == null || report.ordersReadable() == null || report.paymentsReadable() == null
                || report.readable() != (report.ordersReadable() && report.paymentsReadable())
                || !report.ordersReadable() && !report.paymentsReadable()) {
                return Optional.of(Result.UNREADABLE);
            }
            return report.orders().isEmpty() && !(report.readable() && report.emptyGrounded()) ? Optional.of(Result.UNREADABLE) : Optional.empty();
        }
        if (!report.readable() || flow.kind() == PaymentKind.AUTH && approvals.isEmpty()) {
            return Optional.of(Result.UNREADABLE);
        }
        if (flow.kind() == PaymentKind.ORDER_SHEET && sheets(flow).isEmpty()) {
            return Optional.of(Result.AMBIGUOUS);
        }
        return report.orders().isEmpty() && !report.emptyGrounded() ? Optional.of(Result.UNREADABLE) : Optional.empty();
    }


    /**
     * 판정 모델의 답을 서버가 받아들이는 결과로 바꾼다. 서버가 지키는 안전 경계다.
     *
     * <ul>
     * <li>마지막 선택에서 어느 한 내역을 읽지 못했으면 "없다" 의 근거가 모자라 읽지 못함으로 둔다. 다시 누르기는 두 내역을 모두 읽었을 때만 한다(설계 「내역 보고와
     * 판정」)</li>
     * <li>인증 묶음과 마지막 선택의 "있다" 는 고른 줄의 금액이 사람이 승인한 금액을 넘지 않을 때만 완료로 받는다. 금액은 모델이 옮긴 값이 아니라 고른 줄에서 읽고, 상한은
     * 고른 주문과 상품, 옵션, 수량이 같은 승인값으로 좁힌다. 번호가 없거나 범위를 벗어나거나, 그 줄에 금액이 없거나, 상한을 넘으면 애매다. 마지막 선택은 고른 줄이 주문
     * 내역이고 주문이 성립한 상태여야 한다. 주문서 묶음은 승인한 금액이 없어 보지 않는다(스펙 REQ3)</li>
     * <li>"있다" 로 고른 줄에 시간대 표시가 없었으면, 서비스 시간대로 읽은 시각이 결제를 보낸 때와 보고를 받은 때 사이일 때만 받는다. 아니면 애매다</li>
     * <li>"있다" 로 고른 줄과 가릴 수 없는 다른 주문이 있으면 애매다({@link #twin})</li>
     * <li>"없다" 는 줄이 없는 내역마다 비었다고 본 근거가 있을 때만 받는다. 없으면 읽지 못함이다</li>
     * <li>"없다" 는 모든 줄이 이번 결제의 금액과 다르거나 결제를 보낸 때보다 분명히 앞설 때만 받는다. 시간대 표시 없이 앞서 보이는 같은 상품의 줄은 금액이 달라도 분명히 앞서야 한다. 아니면 애매로 바꿔 다시 결제하는 길로 가지 않는다. 세 묶음이 같은 기준을 쓴다</li>
     * <li>주문 내역을 읽지 못하고 결제 내역만 확인했으면 고른 결제 줄의 결제완료 상태, 금액 종류별 승인값과 시각을 확인하고 주문 상세 확인과 구분한다.</li>
     * </ul>
     *
     * @param approvals 판정 기대값을 만든 승인값. 번호가 어긋나지 않게 같은 목록을 준다
     * @param matchedLine 판정 모델이 고른 내역 줄의 번호(1부터). 없으면 null
     * @param matchedOrder 판정 모델이 고른 기대 주문의 번호(1부터). 없으면 null
     * @param receivedAt 내역 보고를 처음 받은 시각. 미래 시각의 결제 줄을 거른다
     * @param zone 날짜만 보이는 줄과 비교할 날짜를 정하는 서비스 시간대
     */
    public static Result accepted(PaymentFlow flow, List<PaymentApproval> approvals, PaymentOrderReport report, Result judged, Integer matchedLine,
        Integer matchedOrder, Instant receivedAt, ZoneId zone) {
        if (twin(flow, approvals, report, judged, matchedLine, matchedOrder)) {
            return Result.AMBIGUOUS;
        }
        if (judged == Result.PAYMENT_FOUND) {
            return matchesPayment(flow, report, matchedLine, matchedOrder, receivedAt) ? Result.PAYMENT_FOUND : Result.AMBIGUOUS;
        }
        if (judged == Result.FOUND && flow.kind() != PaymentKind.ORDER_SHEET && !withinApproved(flow, approvals, report, matchedLine, matchedOrder)) {
            return Result.AMBIGUOUS;
        }
        if (judged == Result.FOUND && numbered(matchedLine, report.orders()) && !timeFits(report.orders().get(matchedLine - 1), flow.orderSince(), receivedAt)) {
            return Result.AMBIGUOUS;
        }
        if (judged == Result.NONE) {
            if (flow.kind() == PaymentKind.LAST_CHOICE && !report.readable()) {
                return Result.UNREADABLE;
            }
            if (!maybePaid(flow, approvals, report, zone).isEmpty()) {
                return Result.AMBIGUOUS;
            }
            return report.emptyGrounded() ? Result.NONE : Result.UNREADABLE;
        }
        return judged;
    }


    /**
     * 시간대 표시가 없던 줄의 시각이 서비스 시간대의 시각으로 말이 되는가. 결제를 보낸 때보다 앞서거나 아직 오지 않은 시각이면 다른 나라 시각일 수 있다. 화면이 분까지만
     * 보이고 가게의 시계가 몇 초 다를 수 있어 분 단위로 비교한다.
     */
    private static boolean timeFits(PaymentOrderReport.Line line, Instant sentAt, Instant receivedAt) {
        return line.orderedAt() == null || line.timeZoneShown()
            || !line.orderedAt().truncatedTo(ChronoUnit.MINUTES).isAfter(receivedAt.truncatedTo(ChronoUnit.MINUTES))
                && !line.orderedAt().truncatedTo(ChronoUnit.MINUTES).isBefore(sentAt.truncatedTo(ChronoUnit.MINUTES));
    }


    /**
     * "있다" 로 고른 줄과 가릴 수 없는 다른 주문이 있는가. 같은 내역, 같은 때에 상품과 금액이 같은 줄이다. 두 번 결제됐을 수 있어 막은 까닭을 따로 알린다.
     *
     * <p>주문 번호가 같으면 한 주문이고, 이미 취소된 주문은 세지 않는다. 고른 줄이 승인한 옵션, 수량과 어긋나지 않고 다른 줄이 승인값, 고른 줄과 모두 분명히 다르면 가릴 수 있는
     * 주문이다. 고른 줄이 승인과 다르면 판정이 줄을 잘못 골랐을 수 있어 가릴 수 없다고 본다.
     *
     * @param matchedOrder 판정 모델이 고른 기대 주문의 번호(1부터). 모르면 승인값과 대조하지 못해 가릴 수 없다고 본다
     */
    public static boolean twin(PaymentFlow flow, List<PaymentApproval> approvals, PaymentOrderReport report, Result judged, Integer matchedLine, Integer matchedOrder) {
        var lines = report.orders();
        if (judged != Result.FOUND && judged != Result.PAYMENT_FOUND || !numbered(matchedLine, lines)) {
            return false;
        }
        var matched = lines.get(matchedLine - 1);
        var items = items(flow, approvals);
        var approved = numbered(matchedOrder, items) ? items.get(matchedOrder - 1) : null;
        boolean fits = approved != null && !approved.differs(matched);
        // 고른 줄에 옵션이나 수량이 보이지 않으면 그 값으로는 다른 줄과 가릴 수 없다
        var shown = new Item(matched.options(), matched.quantity());
        return IntStream.range(0, lines.size()).filter(index -> index != matchedLine - 1).mapToObj(lines::get)
            .anyMatch(line -> line.source() == matched.source() && line.sameTime(matched) && sameProductStrict(line.product(), matched.product())
                && Objects.equals(line.amountKrw(), matched.amountKrw()) && (line.orderKey() == null || !line.orderKey().equals(matched.orderKey()))
                && !line.canceled() && !(fits && approved.differs(line) && shown.differs(line)));
    }


    /** 상품이 같은 두 시도의 옵션, 수량이나 판매처가 다른데, 내역 줄에 다른 값이 보이지 않아 어느 시도의 주문인지 가릴 수 없는가. 내역 줄은 판매처를 갖지 않아, 판매처만 다르면 언제나 가릴 수 없다. */
    public static boolean hidesDifference(ChoicePayment.Attempt left, ChoicePayment.Attempt right, PaymentOrderReport.Line line) {
        boolean options = !left.options().stream().sorted().toList().equals(right.options().stream().sorted().toList());
        boolean quantity = left.quantity() != right.quantity();
        return (options || quantity || !sameProductStrict(left.store(), right.store())) && sameProductStrict(left.product(), right.product())
            && !(options && line.options() != null) && !(quantity && line.quantity() != null);
    }


    /** 승인했거나 주문서에서 읽었거나, 내역에서 고른 줄에 보인 옵션과 수량이다. */
    private record Item(List<String> options, Integer quantity) {

        /** 내역 줄의 옵션이나 수량이 분명히 다른가. 어느 한쪽이 보이지 않으면 다르다고 하지 않는다. */
        boolean differs(PaymentOrderReport.Line line) {
            return quantity != null && line.quantity() != null && !quantity.equals(line.quantity()) || !PaymentOptions.maybeSame(options, line.options());
        }
    }


    /** 판정에 준 기대 주문과 같은 차례다. */
    private static List<Item> items(PaymentFlow flow, List<PaymentApproval> approvals) {
        return switch (flow.kind()) {
            case AUTH -> approvals.stream().map(approval -> new Item(approval.options(), approval.quantity())).toList();
            case ORDER_SHEET -> sheets(flow).stream().map(sheet -> new Item(sheet.options(), sheet.quantity())).toList();
            case LAST_CHOICE -> flow.choice().attempts().stream().map(attempt -> new Item(attempt.options(), attempt.quantity())).toList();
        };
    }


    /** 결제 내역만 확인한 경우 주문 완료는 확정하지 않는다. 모델이 고른 결제 줄의 금액과 상태를 봉인한 시도와 대조한다. */
    private static boolean matchesPayment(PaymentFlow flow, PaymentOrderReport report, Integer matchedLine, Integer matchedOrder, Instant receivedAt) {
        if (flow.kind() != PaymentKind.LAST_CHOICE || !Boolean.FALSE.equals(report.ordersReadable()) || !Boolean.TRUE.equals(report.paymentsReadable())
            || !numbered(matchedLine, report.orders()) || !numbered(matchedOrder, flow.choice().attempts())) {
            return false;
        }
        var line = report.orders().get(matchedLine - 1);
        var attempt = flow.choice().attempts().get(matchedOrder - 1);
        return line.source() == PaymentOrderReport.Source.PAYMENTS && "CONFIRMED".equals(line.status())
            && line.amountKrw() != null && !attempt.totalUnread() && ("CHARGE".equals(line.amountKind()) && line.amountKrw() == attempt.chargeKrw()
                || "ORDER_TOTAL".equals(line.amountKind()) && line.amountKrw() == attempt.orderTotalKrw())
            && line.orderedAt() != null && !line.orderedAt().isAfter(receivedAt) && attempt.sentAt() != null
            && !line.orderedAt().truncatedTo(ChronoUnit.MINUTES)
                .isBefore(attempt.sentAt().truncatedTo(ChronoUnit.MINUTES));
    }


    /**
     * 이번 결제일 수 있는 줄이다. 하나라도 있으면 판정 모델의 "없다" 를 받지 않고, 사용자에게 물을 때 짚는다. 두 번 결제를 막는 경계라 금액이 이번 결제의 어느 금액과도 다르거나 보낸 때보다 분명히 앞선 줄만 다른 주문으로 본다.
     * 금액이나 시각이 보이지 않으면 이번 결제일 수 있다. 시간대 표시가 없던 줄은 보낸 때보다 앞서 보여도 그대로 믿을 수 없어, 상품 이름이 같으면 금액이 달라도 분명히 앞선 줄만 다른 주문으로 본다. 출처, 상태, 상품 이름, 금액 종류로는 빼지 않는다. 취소나 대기 줄도 이번 주문이면 사람이 확인해야 한다.
     */
    public static List<PaymentOrderReport.Line> maybePaid(PaymentFlow flow, List<PaymentApproval> approvals, PaymentOrderReport report, ZoneId zone) {
        List<Sent> sent = sent(flow, approvals);
        return report.orders().stream().filter(line -> maybePaid(sent, line, zone)).toList();
    }


    /**
     * 결과가 애매할 때 사용자에게 이번 결제인지 물을 줄이다. 판정 모델이 "없다" 고 했으면 서버가 그 답을 받지 않은 까닭인 줄만 묻는다. 모델도 애매하다고 했으면 쿠폰이나 배송비로 금액이
     * 달라진 이번 결제일 수 있어, 금액이 달라도 보낸 때보다 분명히 앞선 줄만 뺀다.
     */
    public static List<PaymentOrderReport.Line> toAsk(PaymentFlow flow, List<PaymentApproval> approvals, PaymentOrderReport report, Result judged, ZoneId zone) {
        if (judged == Result.NONE) {
            return maybePaid(flow, approvals, report, zone);
        }
        List<Sent> sent = sent(flow, approvals);
        return report.orders().stream().filter(line -> sent.stream().anyMatch(payment -> !before(line, payment.at(), zone))).toList();
    }


    private static boolean maybePaid(List<Sent> sent, PaymentOrderReport.Line line, ZoneId zone) {
        return sent.stream().anyMatch(payment -> payment.maybe(line) && !before(line, payment.at(), zone));
    }


    /**
     * 내역을 제대로 읽지 못한 보고에 이번 마지막 선택의 주문일 수 있는 줄이 있는가. 상품과 금액이 모두 분명히 다르거나 보낸 때보다 분명히 앞선 줄만 다른 주문으로 본다. 상품이나
     * 금액이 보이지 않으면 이번 주문일 수 있다.
     */
    public static boolean maybeThis(PaymentFlow flow, PaymentOrderReport report, ZoneId zone) {
        List<Sent> sent = sent(flow.choice());
        return report.orders().stream().anyMatch(line -> maybePaid(sent, line, zone)
            || sent.stream().anyMatch(payment -> maybeSameProduct(payment.product(), line.product()) && !before(line, payment.at(), zone)));
    }


    /** 내역은 상품 이름을 줄이거나 덧붙여 보일 수 있어, 한쪽이 다른 쪽을 담으면 같은 상품일 수 있다고 본다. */
    private static boolean maybeSameProduct(String left, String right) {
        String a = normalize(left);
        String b = normalize(right);
        return a.contains(b) || b.contains(a);
    }


    /**
     * 고른 줄이 마지막 시도의 주문이고, 이번 구매로 나갔을 수 있는 다른 주문이 내역에 없는가. 앞 시도의 주문이 늦게 나타났을 수 있으므로 하나라도 가릴 수 없으면 거짓이다. 다른
     * 주문일 수 있는 줄의 기준은 "없다" 를 받을 때와 같다.
     *
     * <p>한 주문이 주문 내역과 결제 내역에 한 줄씩 보일 수 있다. 다른 내역의 줄 하나가 마지막 제출 뒤의 것이면 고른 주문의 줄로 본다.
     *
     * @param picked {@code report} 에서 고른 줄
     */
    public static boolean onlyCurrent(ChoicePayment choice, PaymentOrderReport report, PaymentOrderReport.Line picked, ZoneId zone) {
        if (!choice.currentPaid(picked)) {
            return false;
        }
        List<Sent> sent = sent(choice);
        var others = report.orders().stream().filter(line -> line != picked && (line.orderKey() == null || !line.orderKey().equals(picked.orderKey())))
            .filter(line -> maybePaid(sent, line, zone)).toList();
        return others.isEmpty() || others.size() == 1 && others.getFirst().source() != picked.source() && choice.currentPaid(others.getFirst());
    }


    /**
     * 이번 결제로 나갔을 수 있는 상품과 금액들, 보낸 시각이다.
     *
     * @param amounts 내역에 보일 수 있는 금액. 주문서에서 금액을 읽지 못했으면 비어 있고, 어느 금액이든 이번 결제일 수 있다
     * @param at 보낸 시각. 모르면 null 이고, 앞선 줄을 가리지 못한다
     */
    private record Sent(String product, List<Long> amounts, Instant at) {

        boolean maybe(PaymentOrderReport.Line line) {
            return line.amountKrw() == null || amounts.isEmpty() || amounts.contains(line.amountKrw())
                || looksEarlier(line) && !line.timeZoneShown() && sameProductStrict(product, line.product());
        }


        private boolean looksEarlier(PaymentOrderReport.Line line) {
            return line.orderedAt() != null && (at == null || line.orderedAt().truncatedTo(ChronoUnit.MINUTES).isBefore(at.truncatedTo(ChronoUnit.MINUTES)));
        }
    }


    private static List<Sent> sent(PaymentFlow flow, List<PaymentApproval> approvals) {
        return switch (flow.kind()) {
            case AUTH -> approvals.stream().map(approval -> new Sent(approval.product(), List.of(approval.chargeKrw(), approval.orderTotalKrw()), flow.orderSince())).toList();
            case ORDER_SHEET -> sheets(flow).stream().map(sheet -> new Sent(sheet.product(), Stream.ofNullable(sheet.amountKrw()).toList(), flow.orderSince())).toList();
            case LAST_CHOICE -> sent(flow.choice());
        };
    }


    private static List<Sent> sent(ChoicePayment choice) {
        return choice.attempts().stream().map(attempt -> new Sent(attempt.product(),
            attempt.totalUnread() ? List.of() : List.of(attempt.chargeKrw(), attempt.orderTotalKrw()), attempt.sentAt())).toList();
    }


    /**
     * 줄이 결제를 보낸 때보다 분명히 앞서는가. {@link #EARLIER_MARGIN} 안쪽으로 앞선 줄은 앞섰다고 보지 않는다. 날짜만 보이면 보낸 날의 전날까지 앞섰다고 보지 않는다.
     */
    private static boolean before(PaymentOrderReport.Line line, Instant sentAt, ZoneId zone) {
        if (sentAt == null) {
            return false;
        }
        Instant earliest = sentAt.truncatedTo(ChronoUnit.MINUTES).minus(EARLIER_MARGIN);
        if (line.orderedAt() != null) {
            return line.orderedAt().isBefore(earliest);
        }
        return line.orderedOn() != null && line.orderedOn().isBefore(earliest.atZone(zone).toLocalDate());
    }


    private static boolean withinApproved(PaymentFlow flow, List<PaymentApproval> approvals, PaymentOrderReport report, Integer matchedLine,
        Integer matchedOrder) {
        boolean choice = flow.kind() == PaymentKind.LAST_CHOICE;
        List<PaymentApproval> orders = choice ? flow.choice().attempts().stream().map(ChoicePayment.Attempt::approval).toList() : approvals;
        if (!numbered(matchedLine, report.orders()) || !numbered(matchedOrder, orders)) {
            return false;
        }
        PaymentOrderReport.Line line = report.orders().get(matchedLine - 1);
        if (line.amountKrw() == null || choice && (!Boolean.TRUE.equals(report.ordersReadable()) || line.source() != PaymentOrderReport.Source.ORDERS
            || !"CONFIRMED".equals(line.status()))) {
            return false;
        }
        if (choice && flow.choice().attempts().get(matchedOrder - 1).totalUnread()) {
            // 사람이 배송비를 모르는 채 승인했거나 합계가 없는 화면에서 보냈다. 비교할 금액이 없어 성립한 주문이면 받는다
            return true;
        }
        PaymentApproval matched = orders.get(matchedOrder - 1);
        // 같은 상품을 다른 가격으로 다시 승인했을 수 있어 봉인한 승인값끼리 상품, 옵션, 수량이 같은 것을 함께 본다. 수량이 다른 승인은 금액도 달라 섞지 않는다
        return orders.stream().filter(order -> sameApproved(order, matched))
            .anyMatch(order -> order.withinApproved(line.amountKrw()));
    }


    /** 승인할 때마다 화면에서 다시 읽은 값이라 상품 이름의 띄어쓰기와 기호, 옵션의 순서는 차이로 보지 않는다. */
    private static boolean sameApproved(PaymentApproval left, PaymentApproval right) {
        return normalize(left.product()).equals(normalize(right.product())) && left.quantity() == right.quantity()
            && left.options().stream().sorted().toList().equals(right.options().stream().sorted().toList());
    }


    private static boolean numbered(Integer number, List<?> items) {
        return number != null && number >= 1 && number <= items.size();
    }


    /**
     * 판정 모델에 줄 이 결제의 기대값이다. 첫 제출 시각({@code since})과, 이번 결제로 들어갔을 수 있는 주문들이다. 인증 묶음은 승인값마다, 주문서 묶음은 처음과
     * 지금 주문서 요약, 마지막 선택은 시도마다 하나다.
     *
     * @param sites 마지막 선택의 시도와 내역 읽기의 사이트. 다른 묶음은 {@link PaymentSites#NONE}
     * @param estimates 마지막 선택의 시도마다 사용자가 카드에서 보고 승인한 금액. 합계를 모르는 시도에만 적는다. 견줄 다른 선택이 없으면 빈 목록이다
     * @param zone 시각을 사람이 읽는 시간대로 적는 서비스 시간대
     */
    public static Map<String, Object> expected(PaymentFlow flow, List<PaymentApproval> approvals, PaymentSites sites, List<Optional<Long>> estimates, ZoneId zone) {
        List<Map<String, Object>> orders = new ArrayList<>();
        // 목록의 자리로 번호를 매긴다. 판정 답의 matchedOrder 가 이 번호다
        switch (flow.kind()) {
            case AUTH -> approvals.forEach(approval -> orders.add(order(approval.product(), approval.options(), approval.quantity(),
                Map.of("chargeKrw", approval.chargeKrw(), "orderTotalKrw", approval.orderTotalKrw()))));
            case ORDER_SHEET -> sheets(flow).forEach(sheet -> {
                Map<String, Object> amounts = new LinkedHashMap<>();
                amounts.put("amountKrw", sheet.amountKrw());
                orders.add(order(sheet.product(), sheet.options(), sheet.quantity(), amounts));
            });
            case LAST_CHOICE -> flow.choice().attempts().forEach(attempt -> {
                Map<String, Object> amounts = new LinkedHashMap<>();
                amounts.put("orderTotalKrw", attempt.totalUnread() ? null : attempt.orderTotalKrw());
                amounts.put("chargeKrw", attempt.totalUnread() ? null : attempt.chargeKrw());
                amounts.put("sentAt", attempt.sentAt() == null ? null : attempt.sentAt().atZone(zone).toOffsetDateTime().toString());
                orders.add(order(attempt.product(), attempt.options(), attempt.quantity(), amounts));
            });
        }
        for (int i = 0; i < orders.size(); i++) {
            orders.get(i).put("order", i + 1);
            if (i < sites.attempts().size() && !sites.attempts().get(i).isEmpty()) {
                orders.get(i).put("site", sites.attempts().get(i));
            }
            if (i < estimates.size() && estimates.get(i).isPresent()) {
                orders.get(i).put("approvedEstimateKrw", estimates.get(i).get());
            }
        }
        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("kind", flow.kind().name());
        expected.put("since", flow.orderSince().atZone(zone).toOffsetDateTime().toString());
        expected.put("orders", orders);
        return expected;
    }


    private static Map<String, Object> order(String product, List<String> options, Integer quantity, Map<String, Object> amounts) {
        Map<String, Object> order = new LinkedHashMap<>();
        order.put("product", product);
        order.put("options", options);
        order.put("quantity", quantity);
        order.putAll(amounts);
        return order;
    }


    /** 주문서 묶음에서 비교할 상품이 있는 요약이다. 처음 요약과 다시 연 요약이 같으면 하나만 둔다. */
    private static List<PaymentSheet> sheets(PaymentFlow flow) {
        return Stream.of(flow.orderSheet(), flow.sheet()).filter(sheet -> sheet != null && sheet.hasProduct()).distinct().toList();
    }


    /** 새 승인 카드를 묶음에 붙일 때 쓴다. 정규화 뒤 글이 같을 때만 같은 상품이다. 갈리면 붙이지 않는 쪽이다. */
    public static boolean sameProductStrict(String left, String right) {
        String a = normalize(left);
        return !a.isEmpty() && a.equals(normalize(right));
    }


    /** 글자와 숫자만 소문자로 남긴다. 띄어쓰기와 기호가 달라도 같은 글로 본다. */
    static String normalize(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(value.length());
        value.toLowerCase(Locale.ROOT).codePoints().filter(Character::isLetterOrDigit).forEach(out::appendCodePoint);
        return out.toString();
    }
}
