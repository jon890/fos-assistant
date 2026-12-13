package com.bifos.assistant.connector.payment.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 내역 보고를 승인값이나 주문서 요약과 대조한다. 규칙은 docs/features/connectors/payment-handoff/design.md 의 「내역 대조와 날짜만 보이는
 * 주문」 이 갖는다. 판단이 갈리면 두 번 결제를 막는 쪽(애매)으로 간다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class PaymentOrderMatch {

    public enum Result {
        FOUND,
        NONE,
        AMBIGUOUS,
        UNREADABLE
    }

    private enum When {
        AFTER,
        BEFORE,
        UNDECIDED
    }


    /**
     * @param approvals 묶음의 승인 줄마다 연 승인값. 인증 넘기기에서 하나도 열지 못했으면 빈 목록이다
     */
    /** @param zone 날짜만 보이는 주문을 비교할 때 하한을 날짜로 바꾸는 서비스 시간대 */
    public static Result decide(PaymentFlow flow, List<PaymentApproval> approvals, PaymentOrderReport report, ZoneId zone) {
        if (!report.readable()) {
            return Result.UNREADABLE;
        }
        return flow.kind() == PaymentKind.AUTH ? authentication(flow.orderSince(), approvals, report, zone) : orderSheet(flow, report, zone);
    }


    private static Result authentication(Instant since, List<PaymentApproval> approvals, PaymentOrderReport report, ZoneId zone) {
        if (approvals.isEmpty()) {
            return Result.UNREADABLE;
        }
        boolean ambiguous = false;
        for (PaymentOrderReport.Line line : report.orders()) {
            When when = when(line, since, zone);
            if (when == When.BEFORE) {
                continue;
            }
            for (PaymentApproval approval : approvals) {
                if (!sameProductLoose(line.product(), approval.product()) || quantityDiffers(line, approval.quantity())) {
                    continue;
                }
                if (when == When.AFTER && named(line.product()) && line.amountKrw() != null && approval.amountMatches(line.amountKrw())) {
                    return Result.FOUND;
                }
                ambiguous = true;
            }
        }
        return ambiguous ? Result.AMBIGUOUS : Result.NONE;
    }


    private static Result orderSheet(PaymentFlow flow, PaymentOrderReport report, ZoneId zone) {
        List<String> products = Stream.of(flow.orderSheet(), flow.sheet())
            .filter(sheet -> sheet != null && sheet.hasProduct()).map(PaymentSheet::product).distinct().toList();
        if (products.isEmpty()) {
            // 요약 없이 생긴 사람 몫 멈춤의 묶음은 상품을 대조하지 못하므로 애매로 둔다.
            return Result.AMBIGUOUS;
        }
        Integer quantity = flow.sheet() != null && flow.sheet().quantity() != null ? flow.sheet().quantity()
            : flow.orderSheet() == null ? null : flow.orderSheet().quantity();
        boolean ambiguous = false;
        for (PaymentOrderReport.Line line : report.orders()) {
            if (line.source() != PaymentOrderReport.Source.ORDERS) {
                ambiguous = true;
                continue;
            }
            When when = when(line, flow.orderSince(), zone);
            if (when == When.BEFORE) {
                continue;
            }
            for (String product : products) {
                if (!sameProductLoose(line.product(), product) || quantity != null && quantityDiffers(line, quantity)) {
                    continue;
                }
                if (when == When.AFTER && named(line.product())) {
                    return Result.FOUND;
                }
                ambiguous = true;
            }
        }
        return ambiguous ? Result.AMBIGUOUS : Result.NONE;
    }


    private static When when(PaymentOrderReport.Line line, Instant since, ZoneId zone) {
        if (line.orderedAt() != null) {
            return line.orderedAt().isBefore(since) ? When.BEFORE : When.AFTER;
        }
        if (line.orderedOn() != null) {
            LocalDate from = since.atZone(zone).toLocalDate();
            if (line.orderedOn().isAfter(from)) {
                return When.AFTER;
            }
            return line.orderedOn().isBefore(from) ? When.BEFORE : When.UNDECIDED;
        }
        return When.UNDECIDED;
    }


    private static boolean quantityDiffers(PaymentOrderReport.Line line, int quantity) {
        return line.quantity() != null && line.quantity() != quantity;
    }


    private static boolean named(String product) {
        return !normalize(product).isEmpty();
    }


    /** 내역 대조용이다. 정규화 뒤 한쪽이 다른 쪽을 포함하거나, 한쪽을 읽지 못했으면 같은 상품 후보로 본다. */
    public static boolean sameProductLoose(String left, String right) {
        String a = normalize(left);
        String b = normalize(right);
        return a.isEmpty() || b.isEmpty() || a.contains(b) || b.contains(a);
    }


    /** 새 승인 카드를 묶음에 붙일 때 쓴다. 정규화 뒤 글이 같을 때만 같은 상품이다. 갈리면 붙이지 않는 쪽이다. */
    public static boolean sameProductStrict(String left, String right) {
        String a = normalize(left);
        return !a.isEmpty() && a.equals(normalize(right));
    }


    static String normalize(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(value.length());
        value.toLowerCase(Locale.ROOT).codePoints().filter(Character::isLetterOrDigit).forEach(out::appendCodePoint);
        return out.toString();
    }
}
