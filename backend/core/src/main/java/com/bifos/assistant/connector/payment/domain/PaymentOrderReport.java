package com.bifos.assistant.connector.payment.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 비서가 결제 내역과 주문 내역을 읽어 보고한 주문 후보다. 글은 모델이 화면에서 읽은 값이다.
 *
 * @param readable 읽을 내역을 모두 읽었는가. 하나라도 읽지 못했으면 거짓이다
 * @param emptyHistories 줄이 없는 내역을 비었다고 본 근거
 * @param asked 읽으라고 한 내역. 사용자가 다른 주문이라고 답해 줄을 모두 뺀 내역은 들지 않는다
 * @param otherOrders 사용자가 다른 주문이라고 답해 {@code orders} 에서 뺀 줄의 수. 줄이 비었을 때 읽지 못한 것과 구별하게 판정 모델에 준다
 */
public record PaymentOrderReport(boolean readable, List<Line> orders, Boolean ordersReadable, Boolean paymentsReadable, List<EmptyHistory> emptyHistories, Set<Source> asked, int otherOrders) {


    /** 내역이 취소가 끝난 주문에 보이는 상태다. 글자와 숫자만 남긴 글과 비교한다. */
    private static final Pattern CANCELED = Pattern.compile("(주문|결제)?취소(완료|됨)?|cancell?ed");

    public PaymentOrderReport(boolean readable, List<Line> orders) {
        this(readable, orders, null, null);
    }


    public PaymentOrderReport(boolean readable, List<Line> orders, Boolean ordersReadable, Boolean paymentsReadable) {
        this(readable, orders, ordersReadable, paymentsReadable, List.of());
    }


    public PaymentOrderReport(boolean readable, List<Line> orders, Boolean ordersReadable, Boolean paymentsReadable, List<EmptyHistory> emptyHistories) {
        this(readable, orders, ordersReadable, paymentsReadable, emptyHistories, EnumSet.allOf(Source.class));
    }


    public PaymentOrderReport(boolean readable, List<Line> orders, Boolean ordersReadable, Boolean paymentsReadable, List<EmptyHistory> emptyHistories, Set<Source> asked) {
        this(readable, orders, ordersReadable, paymentsReadable, emptyHistories, asked, 0);
    }


    public PaymentOrderReport {
        orders = orders == null ? List.of() : List.copyOf(orders);
        emptyHistories = emptyHistories == null ? List.of() : List.copyOf(emptyHistories);
        asked = Set.copyOf(asked);
    }


    /** 주문 내역만 읽으라고 한 보고로 바꾼다. 주문 내역의 읽기 표시가 있으면 그 값이 {@code readable} 이고, 없으면 그대로다. */
    public PaymentOrderReport ordersOnly() {
        return new PaymentOrderReport(ordersReadable == null ? readable : ordersReadable, orders, null, null, emptyHistories, EnumSet.of(Source.ORDERS), otherOrders);
    }


    /** 사용자가 다른 주문이라고 고른 줄을 뺀 보고다. 비었는지는 빼기 전의 줄로 정하므로, 뺀 줄이 있던 내역은 비었다고 본 근거를 다시 묻지 않는다. */
    public PaymentOrderReport without(Predicate<Line> told) {
        var left = orders.stream().filter(told.negate()).toList();
        var unread = asked.stream().filter(source -> !sees(source) || left.stream().anyMatch(line -> line.source() == source))
            .collect(Collectors.toSet());
        return new PaymentOrderReport(readable, left, ordersReadable, paymentsReadable, emptyHistories, unread, otherOrders + orders.size() - left.size());
    }


    /** 읽은 내역에 그 출처의 줄이 있는가. */
    public boolean sees(Source source) {
        return orders.stream().anyMatch(line -> line.source() == source);
    }


    /**
     * 읽으라고 한 내역 가운데 줄이 없는 것마다 비었다고 본 근거가 있는가. 근거가 이번 결제가 보여야 할 화면을 본 것인지는 판정 모델이 정한다
     * ({@code PaymentOrderJudge}).
     */
    public boolean emptyGrounded() {
        return asked.stream().filter(source -> !sees(source))
            .allMatch(source -> emptyHistories.stream().anyMatch(empty -> empty.source() == source && empty.grounded()));
    }


    /**
     * 사이트마다 주문 내역의 줄이나 비었다고 본 근거가 있는가. 여러 사이트의 내역을 한 번에 보고할 때 한 사이트의 줄로 다른 사이트까지 읽었다고 보지 않게 한다. 사이트를 적지 않은 줄과
     * 근거는 어느 사이트의 것으로도 세지 않는다.
     */
    public boolean ordersGrounded(List<String> sites) {
        return sites.stream().allMatch(site -> orders.stream().anyMatch(line -> line.source() == Source.ORDERS && site.equals(line.site()))
            || emptyHistories.stream().anyMatch(empty -> empty.source() == Source.ORDERS && empty.grounded() && site.equals(empty.site())));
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

    /**
     * 줄이 없는 내역을 비었다고 본 근거다.
     *
     * @param seenText 화면이 내역에 대해 보인 글
     * @param viewedRange 본 기간과 걸러 보는 조건
     * @param site 그 내역을 읽은 사이트(등록 도메인). 적지 않았거나 정하지 못했으면 null
     */
    public record EmptyHistory(Source source, String seenText, String viewedRange, String site) {
        public EmptyHistory(Source source, String seenText, String viewedRange) {
            this(source, seenText, viewedRange, null);
        }


        boolean grounded() {
            return seenText != null && !seenText.isBlank() && viewedRange != null && !viewedRange.isBlank();
        }
    }

    /**
     * 주문 한 줄이다. 시각이 보이면 {@code orderedAt}, 날짜만 보이면 {@code orderedOn} 을 담는다.
     *
     * @param quantity 보이지 않으면 null
     * @param amountKrw 보이지 않으면 null
     * @param timeZoneShown 화면에 {@code orderedAt} 의 시간대가 적혀 있었는가. 거짓이면 화면의 시각을 서비스 시간대로 읽은 값이라 다른 나라 시각일 수 있다
     * @param site 비서가 그 줄을 읽었다고 적은 사이트(등록 도메인). 적지 않았거나 정하지 못했으면 null
     */
    public record Line(String product, Long amountKrw, Integer quantity, Instant orderedAt, LocalDate orderedOn, Source source, String status, String orderKey, List<String> options, String amountKind, boolean timeZoneShown, String site) {
        public Line(String product, Long amountKrw, Integer quantity, Instant orderedAt, LocalDate orderedOn, Source source, String status) {
            this(product, amountKrw, quantity, orderedAt, orderedOn, source, status, null, null, null);
        }


        public Line(String product, Long amountKrw, Integer quantity, Instant orderedAt, LocalDate orderedOn, Source source, String status, String orderKey, List<String> options, String amountKind) {
            this(product, amountKrw, quantity, orderedAt, orderedOn, source, status, orderKey, options, amountKind, false);
        }


        public Line(String product, Long amountKrw, Integer quantity, Instant orderedAt, LocalDate orderedOn, Source source, String status, String orderKey, List<String> options, String amountKind, boolean timeZoneShown) {
            this(product, amountKrw, quantity, orderedAt, orderedOn, source, status, orderKey, options, amountKind, timeZoneShown, null);
        }


        public Line {
            options = options == null ? null : List.copyOf(options);
        }


        /**
         * 이 줄이 가장 늦게 주문됐을 수 있는 시각이다. 결제를 보낸 때는 초보다 잘게 적히므로, 화면이 보인 단위의 끝까지로 넓혀야 같은 때의 주문이 앞선 것으로 보이지
         * 않는다. 보고에는 어디까지 보였는지가 없어, 초가 0이면 분까지만 보인 것으로 본다. 시각이 보이지 않으면 null 이다.
         */
        public Instant latestAt() {
            if (orderedAt == null || orderedAt.getNano() != 0) {
                return orderedAt;
            }
            boolean minute = orderedAt.equals(orderedAt.truncatedTo(ChronoUnit.MINUTES));
            return orderedAt.plus(1, minute ? ChronoUnit.MINUTES : ChronoUnit.SECONDS).minusNanos(1);
        }


        /** 이미 취소가 끝난 주문인가. 취소를 청했거나 처리하는 중이면 아직 결제돼 있을 수 있어 아니다. */
        boolean canceled() {
            return status != null && CANCELED.matcher(PaymentOrderMatch.normalize(status)).matches();
        }


        /** 두 줄이 화면이 보인 단위 안에서 같은 때일 수 있는가. 시각이 보이지 않는 줄은 아니다. */
        boolean sameTime(Line other) {
            return orderedAt != null && other.orderedAt != null && !orderedAt.isAfter(other.latestAt()) && !other.orderedAt.isAfter(latestAt());
        }
    }
}
