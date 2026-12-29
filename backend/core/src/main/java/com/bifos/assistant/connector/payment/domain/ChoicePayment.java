package com.bifos.assistant.connector.payment.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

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
     * @param totalUnread 주문 합계를 읽지 못하고 보냈는가. 참이면 두 금액에 배송비가 빠져 있어 내역의 금액과 비교하지 않는다. 이 칸이 없던 기록은 거짓이다
     * @param screens 이 시도로 결제를 보낸 화면의 기억. 보내지 않았거나 이 칸이 생기기 전의 시도면 null 이다
     */
    public record Attempt(UUID id, UUID offerId, long revision, Instant sentAt, String product, String store, List<String> options,
        int quantity, long pointsKrw, String card, String destination, long orderTotalKrw, long chargeKrw, Boolean unpaid, Instant viewedAt,
        Boolean totalUnread, SentScreens screens) {
        public Attempt {
            options = List.copyOf(options);
            unpaid = Boolean.TRUE.equals(unpaid);
            totalUnread = Boolean.TRUE.equals(totalUnread);
        }


        /** 결과를 아직 모르는 시도다. */
        public Attempt(UUID id, UUID offerId, long revision, Instant sentAt, String product, String store, List<String> options, int quantity, long pointsKrw,
            String card, String destination, long orderTotalKrw, long chargeKrw) {
            this(id, offerId, revision, sentAt, product, store, options, quantity, pointsKrw, card, destination, orderTotalKrw, chargeKrw, false, null, false, null);
        }


        /** 이 시도로 사람이 맡긴 주문값이다. 금액 상한 검사에 쓴다. */
        public PaymentApproval approval() {
            return new PaymentApproval(product, options, quantity, chargeKrw, orderTotalKrw);
        }


        /** 같은 주문의 다른 금액이다. 이미 들어간 주문을 찾는 대조에 쓴다. */
        public Attempt at(long orderTotal, long charge) {
            return new Attempt(id, offerId, revision, sentAt, product, store, options, quantity, Math.min(pointsKrw, orderTotal), card, destination, orderTotal, charge, unpaid, viewedAt, totalUnread, screens);
        }


        /** 이미 들어간 주문을 찾아 그때 낸 것으로 남길 때 쓴다. */
        public Attempt sentAt(Instant found) {
            return new Attempt(id, offerId, revision, found, product, store, options, quantity, pointsKrw, card, destination, orderTotalKrw, chargeKrw, unpaid, viewedAt, totalUnread, screens);
        }


        public Attempt unpaid(boolean seen) {
            return new Attempt(id, offerId, revision, sentAt, product, store, options, quantity, pointsKrw, card, destination, orderTotalKrw, chargeKrw, seen, viewedAt, totalUnread, screens);
        }


        /** 사람이 그 화면에서 결제할 수 있어, 결제되지 않았다고 본 기록도 지운다. */
        private Attempt viewed(Instant at) {
            return new Attempt(id, offerId, revision, sentAt, product, store, options, quantity, pointsKrw, card, destination, orderTotalKrw, chargeKrw, false, at, totalUnread, screens);
        }


        private Attempt screens(SentScreens next) {
            return new Attempt(id, offerId, revision, sentAt, product, store, options, quantity, pointsKrw, card, destination, orderTotalKrw, chargeKrw, unpaid, viewedAt, totalUnread, next);
        }


        public PaymentSheet sheet() {
            return new PaymentSheet(store, product, options, quantity, totalUnread ? null : orderTotalKrw);
        }
    }

    /**
     * 결제를 보낸 화면의 기억이다. 다시 뜬 뒤에도 그 결제의 탭을 이어 본다(docs/features/browser/browser-runtime/design.md 의 「결제를 보낸 뒤의 인증 화면」).
     *
     * @param browser 결제를 보낸 브라우저의 표시. 브라우저를 다시 켜면 달라진다
     * @param addresses 그 결제의 탭에서 본 주소의 해시. 주소 원문은 두지 않는다
     */
    public record SentScreens(String browser, Set<String> addresses) {
        public SentScreens {
            addresses = Set.copyOf(addresses);
        }
    }


    /** 마지막으로 결제를 보낸 브라우저다. 화면을 기억한 시도가 없으면 비어 있다. */
    public Optional<String> sentBrowser() {
        return attempts.reversed().stream().map(Attempt::screens).filter(Objects::nonNull).map(SentScreens::browser).findFirst();
    }


    /** 결제됐는지 모르는 시도가 그 브라우저에서 남긴 주소다. 모든 시도가 결제되지 않은 것을 확인했으면 비어 있다. */
    public Optional<Set<String>> unsureAddresses(String browser) {
        var unsure = attempts.stream().filter(attempt -> !attempt.unpaid() && attempt.screens() != null && attempt.screens().browser().equals(browser)).toList();
        return unsure.isEmpty() ? Optional.empty()
            : Optional.of(unsure.stream().flatMap(attempt -> attempt.screens().addresses().stream()).collect(Collectors.toSet()));
    }


    /** 보낸 결제의 탭에서 본 주소를 결제됐는지 모르는 마지막 시도에 기억한다. 그런 시도가 없으면 지금 시도다. 다른 브라우저에서 보낸 앞 기억은 버린다. */
    ChoicePayment seen(String browser, String address) {
        int unsure = attempts.size() - 1;
        while (unsure > 0 && attempts.get(unsure).unpaid()) {
            unsure--;
        }
        return changed(attempts.get(unsure).unpaid() ? attempts.size() - 1 : unsure, attempt -> {
            var addresses = new HashSet<>(Set.of(address));
            if (attempt.screens() != null && attempt.screens().browser().equals(browser)) {
                addresses.addAll(attempt.screens().addresses());
            }
            return attempt.screens(new SentScreens(browser, addresses));
        });
    }


    /** 주문 내역이나 완료로 판단한 화면의 주소를 모든 시도의 기억에서 뺀다. */
    ChoicePayment released(String address) {
        return new ChoicePayment(attempts.stream().map(attempt -> {
            if (attempt.screens() == null) {
                return attempt;
            }
            var addresses = new HashSet<>(attempt.screens().addresses());
            addresses.remove(address);
            return attempt.screens(new SentScreens(attempt.screens().browser(), addresses));
        }).toList());
    }


    private ChoicePayment changed(int index, UnaryOperator<Attempt> change) {
        var all = new ArrayList<>(attempts);
        all.set(index, change.apply(all.get(index)));
        return new ChoicePayment(all);
    }


    public Attempt current() {
        return attempts.getLast();
    }


    /** 지금 시도가 결제되지 않은 것을 확인했는지 바꾼다. 앞 시도의 기록은 그대로 둔다. */
    ChoicePayment unpaid(boolean seen) {
        return changed(attempts.size() - 1, attempt -> attempt.unpaid(seen));
    }


    /** 새로 고르는 동안 사람이 지금 시도의 결제 화면을 열었다. */
    ChoicePayment viewed(Instant at) {
        return changed(attempts.size() - 1, attempt -> attempt.viewed(at));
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
