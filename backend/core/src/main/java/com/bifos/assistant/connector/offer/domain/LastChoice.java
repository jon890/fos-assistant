package com.bifos.assistant.connector.offer.domain;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** 마지막 선택의 봉인 원문이다. 조회 번호는 한 개정에서 한 번만 쓰며 사람의 선택을 대신하지 않는다. */
public record LastChoice(long revision, Instant expiresAt, boolean optionsOpened, Selection selection, UUID lookupId, Terms terms,
    Price price, String intent, Change change, Instant resumeAt, Tab tab, boolean reopening) {


    /** 마지막 선택을 받은 뒤 주문서를 채우고 제출하기까지 남겨 두는 시간이다. 선택 단계의 기한이 이보다 먼저 끝나면 이 시간으로 늘린다. */
    public static final Duration CHECKOUT_WINDOW = Duration.ofMinutes(30);

    public LastChoice reopen(Instant now, Instant deadline) {
        require("BUY".equals(intent) && now.isBefore(deadline));
        return new LastChoice(revision + 1, deadline, optionsOpened, selection, null, terms, price, intent, null, now, null, true);
    }


    public LastChoice consumed() {
        return new LastChoice(revision, expiresAt, optionsOpened, selection, null, terms, price, intent, change, null, tab, false);
    }


    public LastChoice prepareAgain(Instant now, boolean retry) {
        return new LastChoice(revision + 1, expiresAt, optionsOpened, selection, null, terms, price, intent, change, now, tab, retry);
    }


    public record Tab(Instant since, String first, String current, String document, boolean moving) {
    }


    public LastChoice withTab(Tab next) {
        return new LastChoice(revision, expiresAt, optionsOpened, selection, lookupId, terms, price, intent, change, resumeAt, next, reopening);
    }


    public record Listing(Long questionId, Long workId, Long subtaskId, Long connectionId, String bindingVersion,
        String connectionVersion, String scope, Long budgetKrw, int quantity, List<Candidate> candidates, Recommendation recommendation, List<Comparison> comparisons) {
        public Listing {
            candidates = List.copyOf(candidates);
            comparisons = comparisons == null ? List.of() : List.copyOf(comparisons);
            require(questionId != null && workId != null && subtaskId != null && Set.of("PREPARE", "BUY").contains(scope));
            require(!candidates.isEmpty() && candidates.stream().map(Candidate::id).distinct().count() == candidates.size());
            require(quantity > 0 && quantity <= 99 && (budgetKrw == null || budgetKrw >= 0));
            if (recommendation != null) {
                var selected = new Selection(recommendation.candidateId(), recommendation.optionIds(), quantity, 0, null);
                candidates.stream().filter(candidate -> candidate.id().equals(selected.candidateId())).findFirst()
                    .orElseThrow(IllegalArgumentException::new).subtotal(selected);
            }
        }


        public Candidate candidate(String id) {
            return candidates.stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow(IllegalArgumentException::new);
        }
    }

    /** 모델이 추천한 후보와 옵션, 표시할 이유 한 줄이다. 사람의 선택과 별도로 저장한다. */
    public record Recommendation(String candidateId, List<String> optionIds, String reason) {
        public Recommendation {
            text(candidateId);
            text(reason);
            optionIds = List.copyOf(optionIds);
        }
    }

    /** 실제로 읽은 서로 다른 구성의 비교 결과다. 빠진 수치는 미확인이고 추천이나 승인 권한을 만들지 않는다. */
    public record Comparison(String title, String store, String configuration, Integer unitCount, String unitLabel,
        Long expectedTotalKrw, Long expectedRewardKrw, Long conditionalRewardKrw, String rewardConditions, String excludedReason) {
        public Comparison {
            text(title);
            for (String value : new String[] {store, configuration, unitLabel, rewardConditions, excludedReason}) {
                if (value != null) {
                    text(value);
                }
            }
            require(unitCount == null || unitCount > 0);
            require((expectedTotalKrw == null || expectedTotalKrw >= 0) && (expectedRewardKrw == null || expectedRewardKrw >= 0)
                && (conditionalRewardKrw == null || conditionalRewardKrw >= 0));
            require(expectedTotalKrw == null || expectedRewardKrw == null || expectedRewardKrw <= expectedTotalKrw);
        }
    }

    public record Candidate(String id, String title, String store, String url, String imageUrl, String compareUrl, long priceKrw,
        Long shippingKrw, String arrival, Long lastPriceKrw, String lastPaidAt, boolean available, List<Variant> options) {
        public Candidate {
            text(id);
            text(title);
            text(store);
            link(url);
            if (imageUrl != null) {
                link(imageUrl);
            }
            if (compareUrl != null) {
                link(compareUrl);
            }
            require(priceKrw >= 0 && (!available || priceKrw > 0) && (shippingKrw == null || shippingKrw >= 0) && (lastPriceKrw == null || lastPriceKrw >= 0));
            options = List.copyOf(options);
            require(options.stream().map(Variant::id).distinct().count() == options.size());
            require(options.stream().map(o -> List.of(o.group(), o.label())).distinct().count() == options.size());
        }


        /** 모든 옵션 묶음에서 품절이 아니고 추가 금액을 확인한 값을 고를 수 있어야 한다. */
        public boolean selectableOptions() {
            return options.stream().allMatch(option -> options.stream()
                .anyMatch(value -> value.group().equals(option.group()) && value.selectable()));
        }


        /** 묶음마다 한 값만 허용한다. 빠졌거나 품절인 옵션을 다른 값으로 바꾸지 않는다. */
        long subtotal(Selection selected) {
            require(available && id.equals(selected.candidateId()));
            Set<String> unmatched = new HashSet<>(selected.optionIds());
            Set<String> groups = new HashSet<>();
            long unit = priceKrw;
            for (Variant option : options) {
                if (unmatched.remove(option.id())) {
                    require(option.selectable() && groups.add(option.group()));
                    unit = Math.addExact(unit, option.extraKrw());
                }
            }
            require(unmatched.isEmpty() && unit > 0 && options.stream().allMatch(o -> groups.contains(o.group())));
            return Math.multiplyExact(unit, selected.quantity());
        }
    }

    public record Variant(String id, String group, String label, String imageUrl, Long extraKrw, boolean soldOut) {
        public Variant {
            text(id);
            text(group);
            text(label);
            if (imageUrl != null) {
                link(imageUrl);
            }
        }


        boolean selectable() {
            return !soldOut && extraKrw != null;
        }
    }


    public record Selection(String candidateId, List<String> optionIds, int quantity, long pointsKrw, UUID cardId) {
        public Selection {
            text(candidateId);
            optionIds = List.copyOf(optionIds);
            require(optionIds.stream().distinct().count() == optionIds.size() && quantity > 0 && quantity <= 99 && pointsKrw >= 0);
        }


        public long pointsFor(long total) {
            return Math.min(pointsKrw, total);
        }


        boolean sameItem(Selection other) {
            return candidateId.equals(other.candidateId) && optionIds.equals(other.optionIds) && quantity == other.quantity;
        }
    }

    /** 카드 번호를 받지 않는다. 화면에서 읽은 발급사와 끝자리만 그 조회의 임의 번호에 연결한다. */
    public record Card(UUID id, String issuer, String lastFour) {
        public Card {
            require(id != null && issuer != null && issuer.matches("[\\p{L} .&-]{1,40}") && lastFour != null && lastFour.matches("[0-9]{4}"));
        }


        public String label() {
            return issuer + " •••• " + lastFour;
        }
    }

    public record Terms(Long shippingKrw, Long discountKrw, String destination, boolean pointsSupported, Long balanceKrw,
        Long usableKrw, boolean cardsSupported, List<Card> cards, boolean ready, Long orderSubtotalKrw, Long orderTotalKrw,
        Integer quantity, List<String> options, String failureReason) {
        public Terms {
            cards = List.copyOf(cards);
            options = options == null ? null : List.copyOf(options);
            require(quantity == null || quantity > 0 && quantity <= 99);
            if (options != null) {
                require(options.stream().allMatch(option -> !option.isBlank() && option.length() <= 401 && option.chars().noneMatch(Character::isISOControl)));
            }
            require((shippingKrw == null || shippingKrw >= 0) && (discountKrw == null || discountKrw >= 0) && (balanceKrw == null || balanceKrw >= 0)
                && (usableKrw == null || usableKrw >= 0) && (pointsSupported || balanceKrw == null && usableKrw == null));
            require((orderSubtotalKrw == null || orderSubtotalKrw >= 0) && (orderTotalKrw == null || orderTotalKrw >= 0));
            if (failureReason != null) {
                text(failureReason);
            }
            if (shippingKrw != null && discountKrw != null && orderSubtotalKrw != null && orderTotalKrw != null) {
                if (Math.subtractExact(Math.addExact(orderSubtotalKrw, shippingKrw), discountKrw) != orderTotalKrw) {
                    throw new OrderTotalMismatch();
                }
            }
            require((cardsSupported || cards.isEmpty()) && cards.stream().map(Card::id).distinct().count() == cards.size()
                && cards.stream().map(Card::label).distinct().count() == cards.size());
        }


        public boolean completeTotal() {
            return shippingKrw != null && discountKrw != null && orderSubtotalKrw != null && orderTotalKrw != null;
        }


        public long limit(long total) {
            return balanceKrw == null || usableKrw == null ? 0 : Math.min(total, Math.min(balanceKrw, usableKrw));
        }
    }

    public record Price(long orderTotalKrw, long chargeKrw) {
        public Price {
            require(orderTotalKrw >= 0 && chargeKrw >= 0 && chargeKrw <= orderTotalKrw);
        }
    }

    public record Change(Price before, Price after, boolean pending, boolean declined) {
    }

    public static final class OrderTotalMismatch extends IllegalArgumentException {
    }


    public static LastChoice open(Instant expiry) {
        return new LastChoice(1, expiry, false, null, null, null, null, null, null, null, null, false);
    }


    public LastChoice preview(Listing listing, Selection item, Instant now) {
        require(intent == null && now.isBefore(expiresAt));
        Candidate candidate = listing.candidate(item.candidateId());
        require(candidate.selectableOptions());
        if (item.optionIds().isEmpty() && !candidate.options().isEmpty()) {
            require(candidate.available() && item.pointsKrw() == 0 && item.cardId() == null);
            if (candidate.options().stream().map(Variant::group).distinct().count() < candidate.options().size()) {
                Instant deadline = optionsOpened ? expiresAt : now.plus(Duration.ofMinutes(30));
                return new LastChoice(revision + 1, deadline, true, item, null, null, null, null, null, null, null, false);
            }
            item = new Selection(item.candidateId(), candidate.options().stream().map(Variant::id).toList(), item.quantity(), 0, null);
        }
        candidate.subtotal(item);
        UUID cardId = item.cardId();
        if (item.pointsKrw() > 0 || cardId != null) {
            require(terms != null && terms.completeTotal() && price != null && matchesConfiguration(listing, terms.quantity(), terms.options())
                && selection.sameItem(item) && item.pointsKrw() <= terms.limit(price.orderTotalKrw())
                && (cardId == null || terms.cards().stream().anyMatch(card -> card.id().equals(cardId))));
        }
        return new LastChoice(revision + 1, expiresAt, optionsOpened, item, UUID.randomUUID(), null, null, null, null, now, selection != null && selection.sameItem(item) ? tab : null, false);
    }


    public LastChoice report(Listing listing, UUID lookup, Terms read, Instant now) {
        require(lookupId != null && lookupId.equals(lookup) && now.isBefore(expiresAt));
        boolean matched = matchesConfiguration(listing, read.quantity(), read.options());
        require(!read.ready() || matched && read.completeTotal());
        // 실제 주문 합계를 확인하기 전에는 할인된 후보 가격으로 승인할 금액을 계산하지 않는다.
        Long total = matched && read.completeTotal() ? read.orderTotalKrw() : null;
        if (total == null) {
            Selection current = new Selection(selection.candidateId(), selection.optionIds(), selection.quantity(), 0, null);
            return new LastChoice(revision + 1, expiresAt, optionsOpened, current, null, read, null, null, null, null, tab, false);
        }
        long points = selection.pointsKrw() <= read.limit(total) ? selection.pointsKrw() : 0;
        Selection current = new Selection(selection.candidateId(), selection.optionIds(), selection.quantity(), points, null);
        return new LastChoice(revision + 1, expiresAt, optionsOpened, current, null, read, new Price(total, total - points), null, null, null, tab, false);
    }


    public boolean selectable(Listing listing) {
        return terms != null && terms.ready() && terms.completeTotal() && price != null && intent == null && matchesConfiguration(listing, terms.quantity(), terms.options())
            && (listing.budgetKrw() == null || price.orderTotalKrw() <= listing.budgetKrw())
            && ("PREPARE".equals(listing.scope()) || price.orderTotalKrw() == terms.limit(price.orderTotalKrw()) || !terms.cards().isEmpty());
    }


    /** 화면에서 확인한 옵션을 모델이 선택지의 이름에 대응시킨 결과와 주문 수량을 대조한다. */
    public boolean matchesConfiguration(Listing listing, Integer quantity, List<String> options) {
        return selection != null && quantity != null && quantity == selection.quantity() && options != null
            && selectedOptions(listing).stream().sorted().toList().equals(options.stream().sorted().toList());
    }


    public List<String> selectedOptions(Listing listing) {
        return listing.candidate(selection.candidateId()).options().stream()
            .filter(option -> selection.optionIds().contains(option.id())).map(option -> option.group() + " " + option.label()).toList();
    }


    public LastChoice choose(Listing listing, Selection item, String requested, Instant now) {
        require(selectable(listing) && now.isBefore(expiresAt) && selection.sameItem(item) && listing.scope().equals(requested));
        long total = price.orderTotalKrw();
        require(item.pointsKrw() <= terms.limit(total));
        long charge = total - item.pointsKrw();
        if ("PREPARE".equals(requested)) {
            require(item.pointsKrw() == 0 && item.cardId() == null);
        } else {
            require(charge == 0 ? item.cardId() == null : terms.cards().stream().anyMatch(card -> card.id().equals(item.cardId())));
        }
        // 선택 기한 막바지에 맡겨도 주문서 작성과 금액 확인, 제출 전에 기한이 지나지 않게 맡긴 때부터 다시 센다. 앞당기지는 않는다.
        Instant deadline = later(expiresAt, now.plus(CHECKOUT_WINDOW));
        return new LastChoice(revision + 1, deadline, optionsOpened, item, null, terms, new Price(total, charge), requested, null, now, tab, false);
    }


    private static Instant later(Instant first, Instant second) {
        return first.isAfter(second) ? first : second;
    }


    /** 수락한 값만 다음 비교의 기준으로 삼는다. 가격을 보고하는 쪽은 사람의 입력 API와 분리한다. */
    public LastChoice compare(Price observed, Boolean humanConfirms) {
        require("BUY".equals(intent) && (change == null || !change.pending() && !change.declined()));
        if (price.equals(observed)) {
            return this;
        }
        boolean pending = Boolean.FALSE.equals(humanConfirms) && (observed.orderTotalKrw() > price.orderTotalKrw() || observed.chargeKrw() > price.chargeKrw());
        return new LastChoice(revision + 1, expiresAt, optionsOpened, selection, null, terms, pending ? price : observed, intent, new Change(price, observed, pending, false), null, tab, reopening);
    }


    public LastChoice confirm(boolean accept, Instant now) {
        require(change != null && change.pending() && now.isBefore(expiresAt));
        return new LastChoice(revision + 1, expiresAt, optionsOpened, selection, null, terms, accept ? change.after() : price, intent,
            new Change(change.before(), change.after(), false, !accept), accept ? now : null, tab, reopening);
    }


    private static void link(String value) {
        require(value != null && value.length() <= 2048);
        URI uri = URI.create(value);
        require("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null);
    }


    private static void text(String value) {
        require(value != null && !value.isBlank() && value.length() <= 200 && value.chars().noneMatch(Character::isISOControl));
    }


    private static void require(boolean valid) {
        if (!valid) {
            throw new IllegalArgumentException("invalid purchase choice");
        }
    }
}
