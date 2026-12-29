package com.bifos.assistant.connector.offer.domain;

import com.bifos.assistant.connector.offer.domain.type.ConsentState;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.Getter;

/**
 * 마지막 선택의 봉인 원문이다. 조회 번호는 한 개정에서 한 번만 쓰며 사람의 선택을 대신하지 않는다.
 *
 * @param pickedByPerson 지금 이어 갈 까닭({@code resumeAt})을 사람이 카드에서 눌러 만들었는가. 조건 조회, 마지막 선택, 오른 금액의 수락만 참이다. 제출하지 못했거나 인증이
 * 만료돼 서버가 다시 준비시키면 거짓이다. 이 칸이 없던 카드는 거짓으로 읽어 답 없는 질문이 계속 막게 한다
 * @param chosenAt 사람이 카드에서 마지막 선택을 누른 시각. 오른 금액의 수락이나 다시 준비로는 바꾸지 않는다. 그 전에 올라온 질문만 이 선택으로 정해진 것으로 본다. 이 칸이 없던 카드는
 * 비어 있다
 * @param asked 사람이 합계를 읽어 달라고 고른 카드. 조회마다 카드 번호를 새로 만들어 이름으로 다시 찾는다. 조회가 끝나면 지운다
 * @param orderCheck 화면을 돌려받아 결제 전에 주문 내역을 확인한 기록. 없으면 null
 * @param approvedAt 사람이 마지막으로 승인한 시각. 마지막 선택을 누르거나 오른 금액을 수락한 때만 바뀐다. {@code resumeAt} 은 서버도 바꾸므로 승인 시각으로 쓰지 않는다. 모르면 null 이다
 * @param pastTabs 이 선택이 맡았다가 놓은 탭. 오른 금액을 수락하거나 다시 준비하면 새 탭을 맡는다. 놓은 탭을 사람이 넘겨받아 결제했을 수 있어, 제출하기 전에 그 탭도 함께 본다
 * @param acceptedTotal 사람이 마지막으로 수락한 오른 금액이 화면에서 읽은 주문 합계였는가. 그러면 그 금액에 배송비가 얼마 들었는지 모른다. 이 칸이 없던 카드는 거짓이다
 */
public record LastChoice(long revision, Instant expiresAt, boolean optionsOpened, Selection selection, UUID lookupId, Terms terms,
    Price price, String intent, Change change, Instant resumeAt, Tab tab, boolean reopening,
    List<ChoiceConsent> consents, Card asked, Boolean pickedByPerson, Instant chosenAt, OrderCheck orderCheck, Instant approvedAt, List<String> pastTabs,
    Boolean acceptedTotal) {


    /** 한 카드에 남기는 소식 받기 동의 기록의 한도다. 넘으면 새 동의를 받지 않는다. */
    static final int CONSENTS_MAX = 50;
    /** 요청 수량과 주문 수량으로 받는 값이다. 거절한 답에도 이 글을 그대로 쓴다. */
    public static final String QUANTITY_RANGE = "1부터 99까지의 정수";
    /** 한 줄 글과 주소로 받는 값이다. 보고를 읽는 곳도 같은 글로 거절해, 첫 답만 보고 고칠 수 있게 한다. */
    public static final String TEXT_RANGE = "비어 있지 않은 한 줄 글, 200자까지";
    public static final String LINK_RANGE = "https 로 시작하는 전체 주소, 2048자까지";
    /** 수량을 세는 말의 한도다. 수량 뒤에 붙여 쓰는 짧은 말만 받는다. */
    private static final int UNIT_MAX = 10;
    private static final String AMOUNT_RANGE = "0 이상의 정수";
    private static final String SLOT_GROUP = "극장 이름 전체(지점, 별관까지)와 날짜";
    private static final String SLOT_LABEL = "시각과 상영관(예: 14:30 2관)";

    /** 동의 기록이 없던 카드도 읽는다. */
    public LastChoice {
        consents = consents == null ? List.of() : List.copyOf(consents);
        pastTabs = pastTabs == null ? List.of() : List.copyOf(pastTabs);
        pickedByPerson = Boolean.TRUE.equals(pickedByPerson);
        acceptedTotal = Boolean.TRUE.equals(acceptedTotal);
    }

    /** 마지막 선택을 받은 뒤 주문서를 채우고 제출하기까지 남겨 두는 시간이다. 선택 단계의 기한이 이보다 먼저 끝나면 이 시간으로 늘린다. */
    public static final Duration CHECKOUT_WINDOW = Duration.ofMinutes(30);


    /** @param check 두 내역에 이 주문이 없음을 확인한 기록. 다시 제출하기 전에 같은 내역을 또 읽지 않게 이어 쓴다 */
    public LastChoice reopen(Instant now, Instant deadline, OrderCheck check) {
        require("BUY".equals(intent) && now.isBefore(deadline));
        return new LastChoice(revision + 1, deadline, optionsOpened, selection, null, terms, price, intent, null, now, null, true, consents, null, false, chosenAt, check, approvedAt, withTab(), acceptedTotal);
    }


    /** 조건을 읽지 못했다고 보고한 카드인가. 사람이 다시 읽기를 누르거나 {@link #readAgain} 으로만 다시 읽는다. */
    public boolean unread(Instant now) {
        return intent == null && lookupId == null && terms != null && !terms.ready() && now.isBefore(expiresAt);
    }


    /**
     * 읽지 못한 조건을 버리고 고른 구성을 새 조회 번호로 다시 읽게 한다. 카드와 포인트는 다시 읽은 조건에서 고른다. 로그인 카드를 띄우는 서버가 여는 것이라 사람이
     * 고른 것으로 보지 않는다.
     */
    public LastChoice readAgain(Instant now) {
        require(unread(now));
        Selection item = new Selection(selection.candidateId(), selection.optionIds(), selection.quantity(), 0, null);
        return new LastChoice(revision + 1, expiresAt, optionsOpened, item, UUID.randomUUID(), null, null, null, null, now, tab, false, consents, null, false, chosenAt, null, null, null, null);
    }


    public LastChoice consumed() {
        return new LastChoice(revision, expiresAt, optionsOpened, selection, null, terms, price, intent, change, null, tab, false, consents, null, false, chosenAt, orderCheck, approvedAt, pastTabs, acceptedTotal);
    }


    public LastChoice prepareAgain(Instant now, boolean retry) {
        return new LastChoice(revision + 1, expiresAt, optionsOpened, selection, null, terms, price, intent, change, now, tab, retry, consents, null, false, chosenAt, orderCheck, approvedAt, pastTabs, acceptedTotal);
    }


    /**
     * 승인한 뒤 화면을 사람에게 넘겼다가 돌려받아 결제 전에 주문 내역을 확인한 기록이다.
     *
     * @param startedAt 확인을 시작한 때. 이 뒤에 다시 돌려받은 화면은 확인하지 않은 것이다
     * @param absent 이 주문이 없음을 확인했는가. 아직 보고를 기다리면 거짓이다
     * @param maybeOrdered 읽은 주문이 이번 주문인지 가릴 수 없었는가. 새 카드를 열기 전에 사람에게 먼저 묻거나, 돌려받은 주문서의 구매면 새 카드를 열지 않는다
     * @param earlierUnread 앞 선택의 가게까지 모두 열어 본 기록 없이 가리지 못했는가. 사용자에게 물을 때 앞 선택의 가게도 봐 달라고 한다
     * @param price 내역에서 찾은 금액. 제출하려는 금액이 이와 다르면 그 금액으로 다시 확인한다. 이 칸이 없던 카드는 null 이고 다시 확인한다
     * @param asked 애매해서 질문에 적을 주문들. 사용자의 답은 이 주문들에만 통한다
     * @param partial 읽은 주문을 질문에 다 적지 못했는가
     */
    public record OrderCheck(UUID lookupId, Instant startedAt, boolean absent, Boolean maybeOrdered, Boolean earlierUnread, Price price, List<AskedOrder> asked, Boolean partial) {
        /** 이 칸이 없던 카드도 읽는다. */
        public OrderCheck {
            maybeOrdered = Boolean.TRUE.equals(maybeOrdered);
            asked = asked == null ? List.of() : List.copyOf(asked);
            partial = Boolean.TRUE.equals(partial);
            earlierUnread = Boolean.TRUE.equals(earlierUnread);
        }


        public static OrderCheck of(UUID lookupId, Instant startedAt, boolean absent, Price price) {
            return new OrderCheck(lookupId, startedAt, absent, false, false, price, List.of(), false);
        }


        public OrderCheck doubtful(List<AskedOrder> orders, boolean partial, boolean unread) {
            return new OrderCheck(lookupId, startedAt, false, true, unread, price, orders, partial);
        }


        /** 그때 돌려받은 화면까지 주문이 없음을 확인했는가. */
        public boolean absentSince(Instant returned) {
            return absent && startedAt.isAfter(returned);
        }
    }

    /**
     * 이번 주문인지 사람에게 묻는 주문 한 줄이다.
     *
     * @param key 다시 읽었을 때 알아볼 표식. 주문 번호가 보이지 않았으면 null 이고, 다시 보여도 새 줄로 본다
     * @param shown 질문에 적는 글
     */
    public record AskedOrder(String key, String shown) {
    }


    /** 지금 맡은 탭까지 놓은 탭으로 남긴다. */
    private List<String> withTab() {
        return tab == null ? pastTabs : Stream.concat(pastTabs.stream(), Stream.of(tab.first(), tab.current())).distinct().toList();
    }


    /** 확인 기록만 바꾼다. 사람의 선택은 그대로라 개정은 올리지 않는다. */
    public LastChoice withOrderCheck(OrderCheck next) {
        return new LastChoice(revision, expiresAt, optionsOpened, selection, lookupId, terms, price, intent, change, resumeAt, tab, reopening, consents, asked, pickedByPerson, chosenAt, next, approvedAt, pastTabs, acceptedTotal);
    }


    public record Tab(Instant since, String first, String current, String document, boolean moving, Integer seatNo) {
    }


    /** 동의 기록만 바꾼다. 비서가 받은 조회 번호로 이어서 보고할 수 있게 개정은 올리지 않는다. */
    public LastChoice withConsents(List<ChoiceConsent> next) {
        return new LastChoice(revision, expiresAt, optionsOpened, selection, lookupId, terms, price, intent, change, resumeAt, tab, reopening, next, asked, pickedByPerson, chosenAt, orderCheck, approvedAt, pastTabs, acceptedTotal);
    }


    /** 지금 조회에서 고른 후보의 판매처에 동의를 시도한다고 적는다. 같은 판매처와 쿠폰이 있으면 그 줄을 그대로 둔다. */
    public LastChoice tryConsent(Listing listing, UUID lookup, String coupon) {
        require(lookupId != null && lookupId.equals(lookup));
        String store = listing.candidate(selection.candidateId()).store();
        if (consent(store, coupon).isPresent()) {
            return this;
        }
        require(consents.size() < CONSENTS_MAX);
        var next = new ArrayList<>(consents);
        next.add(new ChoiceConsent(UUID.randomUUID(), store, coupon, ConsentState.TRYING, lookup));
        return withConsents(next);
    }


    public Optional<ChoiceConsent> consent(String store, String coupon) {
        return consents.stream().filter(row -> row.store().equals(store) && row.coupon().equals(coupon)).findFirst();
    }


    public Optional<ChoiceConsent> consent(UUID id) {
        return consents.stream().filter(row -> row.id().equals(id)).findFirst();
    }


    public LastChoice withTab(Tab next) {
        return new LastChoice(revision, expiresAt, optionsOpened, selection, lookupId, terms, price, intent, change, resumeAt, next, reopening, consents, asked, pickedByPerson, chosenAt, orderCheck, approvedAt, pastTabs, acceptedTotal);
    }


    /**
     * @param closedNote 같은 일에서 사용자가 앞서 닫은 결제를 알리는 글. 없으면 null 이다
     * @param quantityUnit 비서가 알린 수량을 세는 말("명", "장"). 화면이 수량을 앞에 붙이므로 숫자는 받지 않는다. 알리지 않았으면 null 이고 서버가 짐작하지 않는다
     * @param picked 앞 카드에서 사람이 마지막으로 고른 회차. 일의 첫 카드면 같은 영화를 예매하던 다른 일의 것이다. 없으면 null 이다
     */
    public record Listing(Long questionId, Long workId, Long subtaskId, Long connectionId, String bindingVersion,
        String connectionVersion, String scope, Long budgetKrw, int quantity, List<Candidate> candidates, Recommendation recommendation, List<Comparison> comparisons, String closedNote, String quantityUnit, Showtime picked) {
        /** 알릴 닫은 결제와 수량을 세는 말, 앞서 고른 회차가 없는 카드다. */
        public Listing(Long questionId, Long workId, Long subtaskId, Long connectionId, String bindingVersion,
            String connectionVersion, String scope, Long budgetKrw, int quantity, List<Candidate> candidates, Recommendation recommendation, List<Comparison> comparisons) {
            this(questionId, workId, subtaskId, connectionId, bindingVersion, connectionVersion, scope, budgetKrw, quantity, candidates, recommendation, comparisons, null, null, null);
        }


        public Listing {
            candidates = List.copyOf(candidates);
            comparisons = comparisons == null ? List.of() : List.copyOf(comparisons);
            require(questionId != null && workId != null && subtaskId != null && Set.of("PREPARE", "BUY").contains(scope));
            field(!candidates.isEmpty() && candidates.stream().map(Candidate::id).distinct().count() == candidates.size(), "candidates", "id 가 서로 다른 후보 하나 이상");
            field(quantity > 0 && quantity <= 99, "quantity", QUANTITY_RANGE);
            amount(budgetKrw, "budgetKrw");
            givenText(quantityUnit, "quantityUnit");
            field(quantityUnit == null || quantityUnit.length() <= UNIT_MAX && quantityUnit.chars().noneMatch(Character::isDigit), "quantityUnit",
                UNIT_MAX + "자까지의 한 줄 글. 화면이 수량을 앞에 붙이므로 숫자 없이 세는 말만 적는다(2명이면 명)");
            for (int i = 0; i < comparisons.size(); i++) {
                Comparison row = comparisons.get(i);
                if (row.candidateId() != null && candidates.stream().noneMatch(candidate -> candidate.id().equals(row.candidateId()) && candidate.offers(row.optionIds()))) {
                    throw new ComparisonMismatch();
                }
                // 금액을 모르는 후보에 붙은 금액은 화면이 그 후보의 값으로 계산하게 된다
                field(!row.amounts() || row.candidateId() == null || candidates.stream().anyMatch(candidate -> candidate.id().equals(row.candidateId()) && candidate.priced()),
                    "comparisons[" + i + "]", "priceKrw 를 비운 후보를 가리키면 금액 칸을 모두 비운 줄");
            }
            if (recommendation != null) {
                recommended(candidates, recommendation, quantity);
            }
        }


        private static void recommended(List<Candidate> candidates, Recommendation recommendation, int quantity) {
            var candidate = candidates.stream().filter(row -> row.available() && row.priced() && row.id().equals(recommendation.candidateId())).findFirst()
                .orElseThrow(() -> new FieldMismatch("recommendation.candidateId", "같은 보고의 candidates 에서 available=true 이고 priceKrw 가 있는 후보의 id"));
            try {
                candidate.subtotal(new Selection(recommendation.candidateId(), recommendation.optionIds(), quantity, 0, null));
            } catch (IllegalArgumentException ex) {
                throw new FieldMismatch("recommendation.optionIds", "추천한 후보의 옵션 묶음마다 하나씩, 품절이 아니고 extraKrw 가 있는 옵션의 id. 옵션이 없으면 빈 목록");
            }
        }


        public Candidate candidate(String id) {
            return candidates.stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow(IllegalArgumentException::new);
        }


        /** 금액을 모르는 회차의 단추가 한 묶음에서 똑같아 보이지 않게 한다. 새 보고만 확인하고 저장한 카드를 읽을 때는 보지 않는다. */
        public void requireDistinctSlots() {
            Set<List<String>> seen = new HashSet<>();
            for (int i = 0; i < candidates.size(); i++) {
                Candidate row = candidates.get(i);
                field(row.priced() || seen.add(List.of(oneSpaced(row.slotGroup()), oneSpaced(row.slotLabel()), ShowtimeName.of(row.title(), row.slotGroup(), row.slotLabel()))), "candidates[" + i + "].slotLabel",
                    "같은 slotGroup 안에서 서로 다른 글. " + SLOT_LABEL + ". 영화가 다르면 title 에 영화 이름을 넣어 구분한다. 같은 회차를 두 번 넣었으면 하나만 남긴다");
            }
        }


        /** 고른 회차를 이어 만든 카드는 결제를 승인받는 카드다. 사람이 회차를 보고 승인하게 두 칸을 모두 받고, 빠진 값을 서버가 앞 카드에서 옮겨 채우지 않는다. */
        public void requireShowtimes() {
            for (int i = 0; i < candidates.size(); i++) {
                Candidate row = candidates.get(i);
                field(row.slotGroup() != null && row.slotLabel() != null, "candidates[" + i + "]." + (row.slotGroup() == null ? "slotGroup" : "slotLabel"),
                    "사람이 고른 회차의 카드라 slotGroup(" + SLOT_GROUP + ")과 slotLabel(" + SLOT_LABEL + ")을 모두 넣는다. " + TEXT_RANGE);
            }
        }


        /** 카드가 후보 값에 수량을 곱하므로 후보 값은 한 개나 한 명의 금액이어야 한다. 새 보고만 확인하고 저장한 카드를 읽을 때는 보지 않는다. */
        public void requireUnitPrices() {
            for (Comparison row : comparisons) {
                if (row.candidateId() != null) {
                    candidate(row.candidateId()).requireUnitPrice(row, quantity);
                }
            }
        }
    }


    /** 모델이 추천한 후보와 옵션, 표시할 이유 한 줄이다. 사람의 선택과 별도로 저장한다. */
    public record Recommendation(String candidateId, List<String> optionIds, String reason) {
        public Recommendation {
            text(candidateId, "candidateId");
            text(reason, "reason");
            optionIds = List.copyOf(optionIds);
        }
    }

    /**
     * 실제로 읽은 서로 다른 구성의 비교 결과다. 빠진 수치는 미확인이고 추천이나 승인 권한을 만들지 않는다.
     *
     * @param expectedTotalKrw 요청 수량({@code Listing.quantity})의 결제 예상액
     * @param candidateId 이 비교가 가리키는 후보. 없으면 후보와 연결하지 않은 비교다
     * @param optionIds 비교한 구성의 옵션. 구성을 정하지 않았으면 null
     * @param discountKrw 받은 것이 확인된 할인. 결제 예상액에 이미 반영돼 있다
     * @param consentCouponKrw 고르면 받을 예정인 소식 받기 쿠폰. 결제 예상액에 넣지 않는다
     */
    public record Comparison(String title, String store, String configuration, Integer unitCount, String unitLabel,
        Long expectedTotalKrw, Long expectedRewardKrw, Long conditionalRewardKrw, String rewardConditions, String excludedReason,
        String candidateId, List<String> optionIds, Long discountKrw, Long consentCouponKrw) {
        public Comparison {
            text(title, "title");
            givenText(store, "store");
            givenText(configuration, "configuration");
            givenText(unitLabel, "unitLabel");
            givenText(rewardConditions, "rewardConditions");
            givenText(excludedReason, "excludedReason");
            field(unitCount == null || unitCount > 0, "unitCount", "1 이상의 정수");
            givenText(candidateId, "candidateId");
            if (optionIds != null) {
                if (candidateId == null) {
                    throw new ComparisonMismatch();
                }
                optionIds = List.copyOf(optionIds);
            }
            amount(discountKrw, "discountKrw");
            amount(consentCouponKrw, "consentCouponKrw");
            amount(expectedTotalKrw, "expectedTotalKrw");
            amount(expectedRewardKrw, "expectedRewardKrw");
            amount(conditionalRewardKrw, "conditionalRewardKrw");
            field(expectedTotalKrw == null || expectedRewardKrw == null || expectedRewardKrw <= expectedTotalKrw, "expectedRewardKrw", "expectedTotalKrw 를 넘지 않는 정수");
        }


        /** 금액을 하나라도 적었는가. */
        private boolean amounts() {
            return Stream.of(expectedTotalKrw, expectedRewardKrw, conditionalRewardKrw, discountKrw, consentCouponKrw).anyMatch(Objects::nonNull);
        }


        /** 결제 예상액이 이 금액이거나 확인한 할인을 뺀 금액인가. 후보 값에 할인이 이미 들어 있을 수 있어 둘 다 본다. */
        boolean expects(long total) {
            return expectedTotalKrw == total || discountKrw != null && expectedTotalKrw == total - discountKrw;
        }
    }


    /**
     * 비서가 화면에서 읽은 구매 후보다.
     *
     * <p>영화 회차처럼 자리를 골라야 금액이 나오는 후보는 {@code priceKrw} 가 null 이다. 0 은 모른다는 뜻으로 쓰지 않는다. 금액을 모르는 후보는 고를 수만 있고
     * 합계, 비교, 추천, 구매 승인에는 쓰지 못한다. 자리와 금액은 고른 뒤 새 카드로 받으므로 옵션도 없다.
     *
     * @param priceKrw 한 개나 한 명의 금액. 아직 모르면 null
     * @param shippingKrw 0 이면 무료배송이고, 배송이 있는데 읽지 못했으면 null
     * @param noShipping 비서가 배송이 없는 상품이라고 알렸으면 참, 아니면 null. 알리지 않은 후보는 배송이 있는 것으로 본다
     * @param slotGroup 예매 회차의 장소와 날짜. 금액을 모르는 후보는 화면에서 이 이름으로 묶는다
     * @param slotLabel 예매 회차의 시각과 상영관. 금액을 모르는 후보는 이 글이 단추가 된다
     * @param difference 비서가 적은 추천과 다른 점 한 줄. 보내지 않았으면 null
     */
    public record Candidate(String id, String title, String store, String url, String imageUrl, String compareUrl, Long priceKrw,
        Long shippingKrw, Boolean noShipping, String arrival, Long lastPriceKrw, String lastPaidAt, boolean available, List<Variant> options,
        String slotGroup, String slotLabel, String difference) {
        /** 금액을 읽은 후보다. */
        public Candidate(String id, String title, String store, String url, String imageUrl, String compareUrl, long priceKrw,
            Long shippingKrw, Boolean noShipping, String arrival, Long lastPriceKrw, String lastPaidAt, boolean available, List<Variant> options) {
            this(id, title, store, url, imageUrl, compareUrl, priceKrw, shippingKrw, noShipping, arrival, lastPriceKrw, lastPaidAt, available, options, null, null, null);
        }


        public Candidate {
            text(id, "id");
            text(title, "title");
            text(store, "store");
            link(url, "url");
            if (imageUrl != null) {
                link(imageUrl, "imageUrl");
            }
            if (compareUrl != null) {
                link(compareUrl, "compareUrl");
            }
            noShipping = Boolean.TRUE.equals(noShipping) ? true : null;
            field(priceKrw == null ? noShipping != null : priceKrw >= 0 && (!available || priceKrw > 0), "priceKrw",
                "0 이상의 정수. available=true 이면 1 이상. noShipping=true 인 예매에서 금액을 아직 모를 때만 비운다");
            givenText(slotGroup, "slotGroup");
            givenText(slotLabel, "slotLabel");
            field(priceKrw != null || slotGroup != null, "slotGroup", "priceKrw 를 비운 후보면 " + SLOT_GROUP + ". " + TEXT_RANGE);
            field(priceKrw != null || slotLabel != null, "slotLabel", "priceKrw 를 비운 후보면 " + SLOT_LABEL + ". " + TEXT_RANGE);
            amount(shippingKrw, "shippingKrw");
            amount(lastPriceKrw, "lastPriceKrw");
            givenText(difference, "difference");
            field(noShipping == null || shippingKrw == null || shippingKrw == 0, "shippingKrw", "noShipping=true 이면 비우거나 0");
            options = List.copyOf(options);
            field(priceKrw != null || options.isEmpty(), "options", "priceKrw 를 비운 후보면 빈 목록");
            field(options.stream().map(Variant::id).distinct().count() == options.size()
                && options.stream().map(o -> List.of(o.group(), o.label())).distinct().count() == options.size(), "options", "id 도, group 과 label 의 짝도 서로 다른 옵션 목록");
        }


        /** 금액을 읽은 후보인가. 아니면 고를 수만 있고 구매를 맡기지 못한다. */
        public boolean priced() {
            return priceKrw != null;
        }


        /** 사람에게 보일 회차다. 예매가 아니거나 비서가 두 칸 가운데 하나라도 넣지 않았으면 비어 있다. */
        public Optional<String> showtime() {
            return slotGroup == null || slotLabel == null ? Optional.empty() : Optional.of(oneSpaced(slotGroup) + " " + oneSpaced(slotLabel));
        }


        /** 영화 이름을 앞에 붙인 회차다. 이름이 따로 없거나 회차 글에 이미 들어 있으면 붙이지 않는다. */
        public Optional<String> namedShowtime() {
            return showtime().map(showtime -> {
                String name = ShowtimeName.of(title, slotGroup, slotLabel);
                return name.isEmpty() ? showtime : name + " · " + showtime;
            });
        }


        /** 비교한 구성의 옵션이 모두 이 후보의 것이고 묶음마다 하나를 넘지 않는가. 비교만 하는 값이라 품절이어도 된다. */
        boolean offers(List<String> optionIds) {
            if (optionIds == null) {
                return true;
            }
            var chosen = options.stream().filter(option -> optionIds.contains(option.id())).toList();
            return chosen.size() == optionIds.size() && chosen.stream().map(Variant::group).distinct().count() == chosen.size();
        }


        /**
         * 결제 예상액이 수량을 곱하지 않은 금액과 같으면 거절한다. 배송비를 더한 값과 뺀 값을 모두 본다. 후보 값에 이미 수량을 곱했거나 예상액에 한 개 값만 적은 것이다.
         * 여러 개를 사서 배송비가 없어졌거나 할인을 뺀 금액은 받고, 다른 까닭으로 어긋난 금액은 판단하지 않는다.
         */
        void requireUnitPrice(Comparison row, int quantity) {
            if (quantity == 1 || row.expectedTotalKrw() == null) {
                return;
            }
            long extra = comparedOptions(row).stream().filter(option -> option.extraKrw() != null).mapToLong(Variant::extraKrw).sum();
            long shipping = shippingKrw == null ? 0 : shippingKrw;
            long items = Math.multiplyExact(Math.addExact(priceKrw, extra), quantity);
            long total = Math.addExact(items, shipping);
            if (row.expects(total) || row.expects(items)) {
                return;
            }
            long once = Math.addExact(priceKrw, extra);
            long onceWithExtras = Math.addExact(priceKrw, Math.multiplyExact(extra, quantity));
            if (row.expects(once) || row.expects(onceWithExtras) || row.expects(Math.addExact(once, shipping)) || row.expects(Math.addExact(onceWithExtras, shipping))) {
                throw new UnitPriceMismatch(id, quantity, total, row.expectedTotalKrw());
            }
        }


        /** 비교한 구성의 옵션이다. 화면의 {@code filledOptions} 처럼 값이 하나뿐인 묶음은 적지 않아도 고른 것으로 본다. */
        private List<Variant> comparedOptions(Comparison row) {
            return options.stream().filter(option -> row.optionIds() != null && row.optionIds().contains(option.id())
                || options.stream().filter(other -> other.group().equals(option.group())).count() == 1).toList();
        }


        /** 모든 옵션 묶음에서 품절이 아니고 추가 금액을 확인한 값을 고를 수 있어야 한다. */
        public boolean selectableOptions() {
            return options.stream().allMatch(option -> options.stream()
                .anyMatch(value -> value.group().equals(option.group()) && value.selectable()));
        }


        /** 묶음마다 한 값만 허용한다. 빠졌거나 품절인 옵션을 다른 값으로 바꾸지 않는다. */
        long subtotal(Selection selected) {
            require(available && priced() && id.equals(selected.candidateId()));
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
            text(id, "id");
            text(group, "group");
            text(label, "label");
            if (imageUrl != null) {
                link(imageUrl, "imageUrl");
            }
        }


        boolean selectable() {
            return !soldOut && extraKrw != null;
        }
    }

    public record Selection(String candidateId, List<String> optionIds, int quantity, long pointsKrw, UUID cardId) {
        public Selection {
            text(candidateId, "candidateId");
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
            require(id != null);
            if (issuer == null || !issuer.matches("[\\p{L} .&-]{1,40}") || lastFour == null || !lastFour.matches("[0-9]{4}")) {
                throw new CardNameMismatch();
            }
        }


        public String label() {
            return issuer + " •••• " + lastFour;
        }
    }

    /** 한 카드와 포인트 조합에서 읽은 적립의 전체 금액이다. 카드가 없으면 어느 카드로 결제해도 받는 적립이다. */
    public record Reward(UUID cardId, long pointsKrw, Long expectedRewardKrw, Long conditionalRewardKrw, String rewardConditions) {
        public Reward {
            require(pointsKrw >= 0 && (expectedRewardKrw != null || conditionalRewardKrw != null));
            require((expectedRewardKrw == null || expectedRewardKrw >= 0) && (conditionalRewardKrw == null || conditionalRewardKrw >= 0));
            givenText(rewardConditions, "rewardConditions");
        }
    }

    /**
     * 한 카드와 포인트 조합에서 읽은 결과다. 합계를 읽었거나 함께 쓸 수 없는 조합이다. 맞는 줄이 없는 조합은 합계를 모른다.
     *
     * @param cardId 없으면 어느 카드로 결제해도, 카드 없이 포인트로 전액을 내도 같은 줄이다
     * @param pointsKrw 그때 쓰는 포인트. 없으면 1원 이상 쓰는 모든 금액이다
     * @param orderTotalKrw 이 조합의 할인을 뺀, 포인트를 빼기 전 주문 합계
     */
    public record Combination(UUID cardId, Long pointsKrw, Long discountKrw, Long orderTotalKrw, String unavailableReason) {
        public Combination {
            boolean read = discountKrw != null && orderTotalKrw != null;
            boolean unavailable = discountKrw == null && orderTotalKrw == null && unavailableReason != null;
            amount(pointsKrw, "pointsKrw");
            amount(discountKrw, "discountKrw");
            amount(orderTotalKrw, "orderTotalKrw");
            givenText(unavailableReason, "unavailableReason");
            if (read == unavailable || read && unavailableReason != null) {
                throw new CombinationMismatch();
            }
        }


        boolean available() {
            return orderTotalKrw != null;
        }


        private boolean covers(UUID card, long points) {
            return Objects.equals(cardId, card) && (pointsKrw == null ? points > 0 : pointsKrw == points);
        }
    }

    /**
     * 비서가 이번 말과 기억으로 정한 기본값이다. 사람의 선택이나 구매 승인이 아니다.
     *
     * @param pointsKrw 미리 채울 포인트. 정하지 않았으면 null
     * @param reason 고른 까닭. 보여 주기만 한다
     * @param leaveCardEmpty 쓸 카드를 정하지 못해 비워 둔다. 카드와 함께 오면 카드를 버린다
     * @param refusedPointsKrw 그 카드와 함께 쓸 수 없어 서버가 비운 포인트. 비우지 않았으면 null
     * @param cardChanged 우선 카드가 주문서에 없어 다른 카드를 골랐다고 비서가 알렸으면 참, 아니면 null. 고른 카드가 없으면 버린다
     */
    public record Preferred(UUID cardId, Long pointsKrw, String reason, boolean leaveCardEmpty, Long refusedPointsKrw,
        Boolean cardChanged) {
        public Preferred(UUID cardId, Long pointsKrw, String reason, boolean leaveCardEmpty) {
            this(cardId, pointsKrw, reason, leaveCardEmpty, null, null);
        }


        public Preferred {
            cardId = leaveCardEmpty ? null : cardId;
            cardChanged = cardId != null && Boolean.TRUE.equals(cardChanged) ? true : null;
            givenText(reason, "reason");
        }
    }

    public record Terms(Long shippingKrw, Long discountKrw, String destination, boolean pointsSupported, Long balanceKrw,
        Long usableKrw, boolean cardsSupported, List<Card> cards, boolean ready, Long orderSubtotalKrw, Long orderTotalKrw,
        Integer quantity, List<String> options, String failureReason, List<Reward> rewards, Preferred preferred,
        List<Combination> combinations) {

        /** 적립과 기본값을 받기 전 모양이다. */
        public Terms(Long shippingKrw, Long discountKrw, String destination, boolean pointsSupported, Long balanceKrw,
            Long usableKrw, boolean cardsSupported, List<Card> cards, boolean ready, Long orderSubtotalKrw, Long orderTotalKrw,
            Integer quantity, List<String> options, String failureReason) {
            this(shippingKrw, discountKrw, destination, pointsSupported, balanceKrw, usableKrw, cardsSupported, cards, ready, orderSubtotalKrw,
                orderTotalKrw, quantity, options, failureReason, null, null, null);
        }


        public Terms {
            combinations = combinations == null ? List.of() : List.copyOf(combinations);
            rewards = rewards == null ? List.of() : List.copyOf(rewards);
            cards = List.copyOf(cards);
            options = options == null ? null : List.copyOf(options);
            field(quantity == null || quantity > 0 && quantity <= 99, "quantity", QUANTITY_RANGE);
            if (options != null) {
                field(options.stream().allMatch(option -> !option.isBlank() && option.length() <= 401 && option.chars().noneMatch(Character::isISOControl)),
                    "options", "받은 options 이름의 목록. 하나마다 비어 있지 않은 한 줄 401자까지");
            }
            amount(shippingKrw, "shippingKrw");
            amount(discountKrw, "discountKrw");
            amount(balanceKrw, "balanceKrw");
            amount(usableKrw, "usableKrw");
            field(pointsSupported || balanceKrw == null && usableKrw == null, "pointsSupported", "balanceKrw 나 usableKrw 를 보냈으면 true");
            amount(orderSubtotalKrw, "orderSubtotalKrw");
            amount(orderTotalKrw, "orderTotalKrw");
            givenText(failureReason, "failureReason");
            if (shippingKrw != null && discountKrw != null && orderSubtotalKrw != null && orderTotalKrw != null) {
                if (Math.subtractExact(Math.addExact(orderSubtotalKrw, shippingKrw), discountKrw) != orderTotalKrw) {
                    throw new OrderTotalMismatch();
                }
            }
            field(cardsSupported || cards.isEmpty(), "cardsSupported", "cards 에 카드를 넣었으면 true");
            field(cards.stream().map(Card::id).distinct().count() == cards.size() && cards.stream().map(Card::label).distinct().count() == cards.size(),
                "cards", "issuer 와 lastFour 의 짝이 서로 다른 카드 목록");
            if (shippingKrw != null && discountKrw != null && orderSubtotalKrw != null && orderTotalKrw != null) {
                long points = balanceKrw == null || usableKrw == null ? 0 : Math.min(orderTotalKrw, Math.min(balanceKrw, usableKrw));
                long gross = Math.addExact(orderSubtotalKrw, shippingKrw);
                var known = cards;
                if (combinations.stream().anyMatch(row -> !fits(row, known, gross, points))
                    || combinations.stream().map(row -> Arrays.asList(row.cardId(), row.pointsKrw())).distinct().count() != combinations.size()) {
                    throw new CombinationMismatch();
                }
            }
        }


        /** 할인만 다르고 상품 합계와 배송비는 같아야 한다. 포인트로 전액을 내면 카드가 없어야 한다. 함께 쓸 수 없다고 읽은 줄은 금액이 없어 카드만 본다. */
        private static boolean fits(Combination row, List<Card> cards, long gross, long points) {
            boolean listed = row.cardId() == null || cards.stream().anyMatch(card -> card.id().equals(row.cardId()));
            return listed && (!row.available() || gross - row.discountKrw() == row.orderTotalKrw()
                && (row.pointsKrw() == null || row.pointsKrw() <= points && (row.cardId() == null ? row.pointsKrw() <= row.orderTotalKrw() : row.pointsKrw() < row.orderTotalKrw())));
        }


        /**
         * 이 카드와 포인트에 맞는 줄이다. 카드의 줄이 카드 없는 줄보다, 같은 포인트의 줄이 모든 포인트의 줄보다 먼저다. 없으면 합계를 모르는 조합이다.
         * 카드 없이 읽은 합계를 포인트로 모두 내면 카드의 할인을 받지 않으므로 그 줄을 쓴다.
         */
        public Optional<Combination> combinationOf(UUID cardId, long points) {
            var whole = row(null, points).filter(row -> row.available() && row.orderTotalKrw() == points);
            return whole.or(() -> nearest(cardId, points).filter(row -> !row.available() || points < row.orderTotalKrw()));
        }


        /**
         * 이 카드와 포인트의 줄을 읽었는가. 포인트가 그 줄의 합계보다 커서 고를 수 없어도, 다시 읽어 달라질 것이 없으므로 읽은 것이다.
         * 기준 합계를 포인트로 모두 내는 것은 카드 없는 다른 조합이라, 카드로 낼 돈이 남지 않는 카드의 줄만 읽었으면 읽은 것이 아니다.
         */
        boolean covers(UUID cardId, long points) {
            return combinationOf(cardId, points).isPresent() || nearest(cardId, points).isPresent() && (!whole(points) || row(null, points).isPresent());
        }


        /** 이 포인트가 기준 합계를 모두 내는 금액인가. */
        public boolean whole(long points) {
            return orderTotalKrw != null && points > 0 && points == orderTotalKrw;
        }


        private Optional<Combination> nearest(UUID cardId, long points) {
            return row(cardId, points).or(() -> row(null, points));
        }


        private Optional<Combination> row(UUID cardId, long points) {
            return combinations.stream().filter(row -> row.covers(cardId, points))
                .min(Comparator.comparing(row -> row.pointsKrw() == null));
        }


        /** 등록 카드를 읽지 못했는가. 다 읽은 조건에서 카드를 받지 않는 주문이라고 했으면 아니다. */
        boolean cardUnread() {
            return cards.isEmpty() && (cardsSupported || !ready);
        }


        /** 다 읽지 못한 주문에서 읽은 만큼의 금액이다. 주문 합계를 읽지 못했으면 상품 합계에 읽은 배송비와 할인만 셈한다. 읽은 금액이 없으면 null 이다. */
        Long knownTotal() {
            if (orderTotalKrw == null && orderSubtotalKrw == null) {
                return null;
            }
            long known = orderTotalKrw != null ? orderTotalKrw
                : Math.subtractExact(Math.addExact(orderSubtotalKrw, Objects.requireNonNullElse(shippingKrw, 0L)), Objects.requireNonNullElse(discountKrw, 0L));
            return known > 0 ? known : null;
        }


        public boolean completeTotal() {
            return shippingKrw != null && discountKrw != null && orderSubtotalKrw != null && orderTotalKrw != null;
        }


        public long limit(long total) {
            return balanceKrw == null || usableKrw == null ? 0 : Math.min(total, Math.min(balanceKrw, usableKrw));
        }


        /** 이 조회의 카드, 포인트 한도와 주문 합계에 맞지 않는 적립 줄과 기본값만 버린다. 합계를 모르면 맞는지 볼 수 없어 모두 버린다. 조합은 구매를 맡긴 일에만 쓴다. */
        Terms checked(Long total, boolean buying) {
            var kept = new LinkedHashMap<List<Object>, Reward>();
            if (total != null) {
                rewards.stream().filter(row -> listed(row.cardId()) && row.pointsKrw() <= limit(total)
                    && (row.expectedRewardKrw() == null || row.expectedRewardKrw() <= total))
                    .forEach(row -> kept.putIfAbsent(Arrays.asList(row.cardId(), row.pointsKrw()), row));
            }
            return with(List.copyOf(kept.values()), total == null || !buying ? null : checkedDefault(total), total == null || !buying ? List.of() : combinations);
        }


        private Terms with(List<Reward> rows, Preferred chosen, List<Combination> read) {
            return new Terms(shippingKrw, discountKrw, destination, pointsSupported, balanceKrw, usableKrw, cardsSupported, cards, ready, orderSubtotalKrw,
                orderTotalKrw, quantity, options, failureReason, rows, chosen, read);
        }


        /** 버린 값이 있으면 고른 까닭도 화면의 값과 어긋나므로 함께 버린다. */
        private Preferred checkedDefault(long total) {
            if (preferred == null) {
                return null;
            }
            boolean card = listed(preferred.cardId());
            boolean points = preferred.pointsKrw() == null || preferred.pointsKrw() >= 0 && preferred.pointsKrw() <= limit(total);
            return new Preferred(card ? preferred.cardId() : null, points ? preferred.pointsKrw() : null, card && points ? preferred.reason() : null,
                preferred.leaveCardEmpty() || !card, null, preferred.cardChanged());
        }


        private boolean listed(UUID cardId) {
            return cardId == null || cards.stream().anyMatch(card -> card.id().equals(cardId));
        }
    }

    public record Price(long orderTotalKrw, long chargeKrw) {
        public Price {
            require(orderTotalKrw >= 0 && chargeKrw >= 0 && chargeKrw <= orderTotalKrw);
        }
    }

    /** @param totalUnread 바뀐 금액이 주문 합계를 읽지 못한 화면에서 셈한 것인가. 이 칸이 없던 카드는 거짓이다 */
    public record Change(Price before, Price after, boolean pending, boolean declined, Boolean totalUnread) {
        public Change {
            totalUnread = Boolean.TRUE.equals(totalUnread);
        }
    }

    public static final class OrderTotalMismatch extends IllegalArgumentException {
    }

    /** 비교가 같은 보고에 없는 후보나 옵션을 가리킨다. */
    public static final class ComparisonMismatch extends IllegalArgumentException {
    }

    /** 카드와 포인트 조합의 모양이나 합계가 틀렸거나, 같은 보고에 없는 카드이거나, 같은 조합이 두 번 있다. */
    public static final class CombinationMismatch extends IllegalArgumentException {
    }

    /** 후보 값이나 결제 예상액의 수량 기준이 다르다. 그대로 두면 카드가 수량을 두 번 곱하거나 한 개 값만 보인다. */
    public static final class UnitPriceMismatch extends IllegalArgumentException {
        private final String candidateId;
        private final int quantity;
        private final long calculatedKrw;
        private final long expectedKrw;


        UnitPriceMismatch(String candidateId, int quantity, long calculatedKrw, long expectedKrw) {
            this.candidateId = candidateId;
            this.quantity = quantity;
            this.calculatedKrw = calculatedKrw;
            this.expectedKrw = expectedKrw;
        }


        /** 비서가 어느 후보의 금액을 고칠지 아는 글이다. */
        public String detail() {
            return "후보 " + candidateId + " 는 보고한 값에 수량 " + quantity + " 을 곱하면 " + calculatedKrw + "원인데 결제 예상액은 " + expectedKrw + "원이다.";
        }
    }

    /** 카드 이름에 숫자나 허용하지 않는 기호가 있거나 끝 네 자리가 네 숫자가 아니다. 카드 번호가 이름에 섞여 저장되지 않게 막는다. */
    public static final class CardNameMismatch extends IllegalArgumentException {
    }

    /** 보고의 한 칸이 받는 값과 다르다. 비서가 그 칸만 고치도록 칸의 자리와 받는 값을 갖고, 틀린 값은 담지 않는다. */
    @Getter
    public static final class FieldMismatch extends IllegalArgumentException {
        /** 보고 안의 자리다. {@code candidates[0].url} 처럼 적고, 보고 자체이면 빈 글이다. */
        private final String field;
        private final String accepted;


        public FieldMismatch(String field, String accepted) {
            super("invalid purchase choice field");
            this.field = field;
            this.accepted = accepted;
        }


        /** 바깥 칸의 이름을 앞에 붙인다. */
        public FieldMismatch under(String parent) {
            return new FieldMismatch(field.isEmpty() ? parent : parent + "." + field, accepted);
        }
    }


    public static LastChoice open(Instant expiry) {
        return new LastChoice(1, expiry, false, null, null, null, null, null, null, null, null, false, List.of(), null, false, null, null, null, null, null);
    }


    public LastChoice preview(Listing listing, Selection item, Instant now) {
        require(intent == null && now.isBefore(expiresAt));
        Candidate candidate = listing.candidate(item.candidateId());
        require(candidate.selectableOptions());
        if (item.optionIds().isEmpty() && !candidate.options().isEmpty()) {
            require(candidate.available() && item.pointsKrw() == 0 && item.cardId() == null);
            if (candidate.options().stream().map(Variant::group).distinct().count() < candidate.options().size()) {
                Instant deadline = optionsOpened ? expiresAt : now.plus(Duration.ofMinutes(30));
                return new LastChoice(revision + 1, deadline, true, item, null, null, null, null, null, null, null, false, consents, null, false, null, null, null, null, null);
            }
            item = new Selection(item.candidateId(), candidate.options().stream().map(Variant::id).toList(), item.quantity(), 0, null);
        }
        if (candidate.priced()) {
            candidate.subtotal(item);
        } else {
            // 금액을 모르는 후보는 고른 것만 적는다. 계산할 합계도 쓸 포인트와 카드도 없다
            require(candidate.available() && item.optionIds().isEmpty() && item.pointsKrw() == 0 && item.cardId() == null);
        }
        UUID cardId = item.cardId();
        Card card = null;
        if (item.pointsKrw() > 0 || cardId != null) {
            require(terms != null && terms.completeTotal() && price != null && matchesConfiguration(listing, terms.quantity(), terms.options())
                && selection.sameItem(item) && item.pointsKrw() <= terms.limit(price.orderTotalKrw())
                && (cardId == null || terms.cards().stream().anyMatch(row -> row.id().equals(cardId))));
            card = terms.cards().stream().filter(row -> row.id().equals(cardId)).findFirst().orElse(null);
        }
        return new LastChoice(revision + 1, expiresAt, optionsOpened, item, UUID.randomUUID(), null, null, null, null, now, selection != null && selection.sameItem(item) ? tab : null, false, consents, card, true, null, null, null, null, null);
    }


    public LastChoice report(Listing listing, UUID lookup, Terms read, Instant now) {
        require(lookupId != null && lookupId.equals(lookup) && now.isBefore(expiresAt));
        // 금액을 모르는 후보에는 읽지 못했다는 보고만 받는다. 읽은 금액은 새 카드에서 승인받는다
        boolean priced = picked(listing).priced();
        require(priced || !read.ready());
        boolean matched = priced && matchesConfiguration(listing, read.quantity(), read.options());
        require(!read.ready() || matched && read.completeTotal());
        if (!read.ready()) {
            return reportPart(listing, read);
        }
        // 실제 주문 합계를 확인하기 전에는 할인된 후보 가격으로 승인할 금액을 계산하지 않는다.
        Long total = read.orderTotalKrw();
        Terms checked = read.checked(total, "BUY".equals(listing.scope()));
        Preferred preferred = settled(checked, asking(checked), total);
        checked = checked.with(checked.rewards(), preferred, checked.combinations());
        // 기본값은 카드를 미리 채울 뿐이다. intent 는 사람이 마지막 단추를 누를 때만 생긴다.
        Selection current = new Selection(selection.candidateId(), selection.optionIds(), selection.quantity(),
            preferred == null || preferred.pointsKrw() == null ? 0 : preferred.pointsKrw(), preferred == null ? null : preferred.cardId());
        // 고른 조합의 합계는 마지막 선택 때 정한다. 여기서는 카드 할인과 포인트를 쓰지 않은 합계만 둔다.
        return new LastChoice(revision + 1, expiresAt, optionsOpened, current, null, checked, new Price(total, total), null, null, null, tab, false, consents, null, false, null, null, null, null, null);
    }


    /**
     * 다 읽지 못한 조건이다. 읽은 만큼의 금액으로 승인받을 수 있게 그 금액과 카드만 남긴다. 조합마다의 합계와 포인트는 확인하지 못했으므로 받지 않는다. 금액을 하나도 읽지
     * 못했으면 금액을 비우고, 그 카드로는 승인하지 못한다.
     */
    private LastChoice reportPart(Listing listing, Terms read) {
        Long known = readPart(listing, read) ? read.knownTotal() : null;
        Preferred sent = known == null || !"BUY".equals(listing.scope()) ? null : read.checkedDefault(known);
        Preferred preferred = sent == null ? null : new Preferred(sent.cardId(), null, sent.reason(), sent.leaveCardEmpty(), null, sent.cardChanged());
        Selection current = new Selection(selection.candidateId(), selection.optionIds(), selection.quantity(), 0, preferred == null ? null : preferred.cardId());
        return new LastChoice(revision + 1, expiresAt, optionsOpened, current, null, read.with(List.of(), preferred, List.of()), known == null ? null : new Price(known, known),
            null, null, null, tab, false, consents, null, false, null, null, null, null, null);
    }


    /** 다 읽지 못한 조건의 금액이 고른 구성의 것인가. 몇 개의 금액인지 모르면 쓰지 않는다. 옵션은 읽지 못했을 수 있어 다르게 읽었을 때만 거른다. 제출할 때 수량과 옵션을 다시 대조한다. */
    private boolean readPart(Listing listing, Terms read) {
        return picked(listing).priced() && matchesConfiguration(listing, read.quantity(), read.options() == null ? selectedOptions(listing) : read.options());
    }


    /** 카드에 보일 금액이 고른 구성에서 읽은 것인가. */
    public boolean priceRead(Listing listing) {
        return terms.ready() ? terms.completeTotal() && matchesConfiguration(listing, terms.quantity(), terms.options())
            : readPart(listing, terms) && terms.knownTotal() != null;
    }


    /** 사람이 합계를 읽어 달라고 고른 카드와 포인트는 비서의 기본값보다 먼저다. 그 카드가 목록에서 사라졌으면 다른 카드를 대신 고르지 않는다. 카드가 비서의 기본값과 같으면 바뀐 카드 표시도 남긴다. */
    private Preferred asking(Terms read) {
        Preferred preferred = read.preferred();
        if (asked == null && selection.pointsKrw() == 0) {
            return preferred;
        }
        long points = selection.pointsKrw() <= read.limit(read.orderTotalKrw()) ? selection.pointsKrw() : 0;
        if (asked == null) {
            return new Preferred(preferred == null ? null : preferred.cardId(), points, null, preferred != null && preferred.leaveCardEmpty(), null,
                preferred == null ? null : preferred.cardChanged());
        }
        UUID cardId = read.cards().stream().filter(card -> card.label().equals(asked.label())).map(Card::id).findFirst().orElse(null);
        boolean same = cardId != null && preferred != null && cardId.equals(preferred.cardId());
        return new Preferred(cardId, points, null, cardId == null, null, same ? preferred.cardChanged() : null);
    }


    /** 카드와 함께 쓸 수 없는 포인트는 비우고 그 금액을 남긴다. 포인트로 전액을 내면 카드를 비운다. 비운 값을 고른 까닭도 화면의 값과 어긋나므로 함께 버린다. */
    private static Preferred settled(Terms read, Preferred preferred, long total) {
        if (preferred == null || preferred.pointsKrw() == null || preferred.pointsKrw() > total) {
            return preferred;
        }
        long points = preferred.pointsKrw();
        var row = read.combinationOf(preferred.cardId(), points).orElse(null);
        if (row != null && !row.available() && points > 0) {
            return new Preferred(preferred.cardId(), null, null, preferred.leaveCardEmpty(), points, preferred.cardChanged());
        }
        boolean whole = row != null && row.available() && row.orderTotalKrw() == points;
        return whole && preferred.cardId() != null ? new Preferred(null, points, null, false) : preferred;
    }


    /** 미리 골라 둔 카드와 포인트의 합계나 함께 쓸 수 없는 까닭을 읽었는가. 카드를 고르지 않았으면 어느 카드라도 하나를, 그때 포인트로 전액을 내면 카드 없는 줄을 읽어야 한다. */
    public boolean quoted() {
        return terms.covers(selection.cardId(), selection.pointsKrw())
            || selection.cardId() == null && !terms.whole(selection.pointsKrw()) && terms.cards().stream().anyMatch(card -> terms.covers(card.id(), selection.pointsKrw()));
    }


    /** 사람이 지금 고른 후보다. */
    public Candidate picked(Listing listing) {
        return listing.candidate(selection.candidateId());
    }


    /**
     * 사람이 금액을 모르는 후보를 골라 새 카드를 기다리는가. 이 실행이 그 선택을 받고 시작했을 때만 참이다. 그 사이에 다른 후보를 고르면 앞 실행은 새 선택을 덮지
     * 못한다.
     */
    public boolean awaitsPricedCard(Listing listing, Instant startedAt) {
        return unpricedPick(listing) && (lookupId != null || terms != null)
            && (resumeAt == null || !startedAt.isBefore(resumeAt));
    }


    /** 사람이 금액을 모르는 후보를 골라 둔 카드인가. */
    public boolean unpricedPick(Listing listing) {
        return intent == null && selection != null && !picked(listing).priced();
    }


    /**
     * 이 카드 다음에 띄울 카드가 견줄, 사람이 고른 회차다. 금액이 있는 후보는 승인해야 기준이 된다. 승인하지 않았으면 달라졌다는 알림을 보지 못했을 수 있어 앞에서
     * 고른 회차를 그대로 물려준다. 예매가 아니면 null 이다.
     */
    public Showtime lastShowtime(Listing listing) {
        if (selection == null || listing.picked() != null && picked(listing).priced() && intent == null) {
            return listing.picked();
        }
        return Showtime.of(picked(listing)).orElse(listing.picked());
    }


    /** 금액이 있는 후보를 골랐는데 앞 카드에서 고른 회차와 다르면 그 후보의 회차다. */
    public Optional<Showtime> movedShowtime(Listing listing) {
        return selection == null || listing.picked() == null || !picked(listing).priced() ? Optional.empty()
            : Showtime.of(picked(listing)).filter(row -> !row.keeps(listing.picked()));
    }


    /**
     * 구매나 주문서 준비를 맡길 수 있는가. 금액을 모르는 후보를 고른 답은 어떤 조건이 붙어도 구매 승인이 되지 못한다. 합계나 결제수단을 다 읽지 못했어도 읽은 금액이 있으면 그
     * 금액으로 맡길 수 있다. 주문서 준비를 맡긴 선택은 결제를 제출할 권한이 되지 않는다.
     */
    public boolean selectable(Listing listing) {
        if (terms == null || price == null || intent != null || !picked(listing).priced() || !priceRead(listing)) {
            return false;
        }
        return !terms.ready() || "PREPARE".equals(listing.scope()) ? within(listing, price.orderTotalKrw()) : terms.combinations().stream().anyMatch(row -> payable(listing, row));
    }


    private boolean payable(Listing listing, Combination row) {
        return row.available() && within(listing, row.orderTotalKrw()) && (!terms.cards().isEmpty() || terms.cardUnread() || row.orderTotalKrw() == 0
            || row.orderTotalKrw() <= terms.limit(price.orderTotalKrw()) && row.covers(null, row.orderTotalKrw()));
    }


    private static boolean within(Listing listing, long total) {
        return listing.budgetKrw() == null || total <= listing.budgetKrw();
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
        require(item.pointsKrw() <= terms.limit(price.orderTotalKrw()));
        long total = price.orderTotalKrw();
        if ("PREPARE".equals(requested)) {
            require(item.pointsKrw() == 0 && item.cardId() == null);
        } else if (!terms.ready()) {
            // 포인트와 조합마다의 합계는 확인하지 못했다. 읽은 금액으로만 맡긴다
            require(item.pointsKrw() == 0 && payer(item));
        } else {
            // 읽지 않은 조합의 합계를 다른 조합에서 셈하지 않는다. 읽은 조합의 합계로만 맡긴다.
            total = terms.combinationOf(item.cardId(), item.pointsKrw()).map(Combination::orderTotalKrw).orElseThrow(IllegalArgumentException::new);
            require(within(listing, total) && (total == item.pointsKrw() ? item.cardId() == null : payer(item)));
        }
        long charge = total - item.pointsKrw();
        // 선택 기한 막바지에 맡겨도 주문서 작성과 금액 확인, 제출 전에 기한이 지나지 않게 맡긴 때부터 다시 센다. 앞당기지는 않는다.
        Instant deadline = later(expiresAt, now.plus(CHECKOUT_WINDOW));
        return new LastChoice(revision + 1, deadline, optionsOpened, item, null, terms, new Price(total, charge), requested, null, now, tab, false, consents, null, true, now, null, now, null, null);
    }


    /** 화면에서 읽은 카드를 골랐는가. 카드를 읽지 못했으면 카드 없이 맡긴다. */
    private boolean payer(Selection item) {
        return terms.cardUnread() ? item.cardId() == null : terms.cards().stream().anyMatch(card -> card.id().equals(item.cardId()));
    }


    private static Instant later(Instant first, Instant second) {
        return first.isAfter(second) ? first : second;
    }


    /** 카드에 보일 지금 금액이다. {@link #price} 는 사람이 승인하거나 수락한 금액이라 내린 금액으로 바뀌지 않는다. */
    public Price current() {
        return change == null || change.pending() || change.declined() ? price : change.after();
    }


    /** 주문 합계나 청구액이 승인한 금액보다 1원이라도 오르면 늘 사람의 확인을 기다린다. 내린 금액은 알리기만 하고 기준으로 삼지 않는다. 가격을 보고하는 쪽은 사람의 입력 API와 분리한다. */
    public LastChoice compare(Price observed) {
        requireComparable();
        return current().equals(observed) ? this : changed(observed, false);
    }


    private LastChoice changed(Price observed, boolean totalUnread) {
        boolean pending = raised(observed);
        return new LastChoice(revision + 1, expiresAt, optionsOpened, selection, null, terms, price, intent, new Change(pending ? price : current(), observed, pending, false, totalUnread), null, tab, reopening, consents, null, false, chosenAt, orderCheck, approvedAt, pastTabs, acceptedTotal);
    }


    /**
     * 주문 합계를 읽지 못한 화면에서 누를 때의 비교다. 기준은 승인한 금액에서 거기 든 배송비를 뺀 값 하나다. 읽은 금액에 그 배송비를 더해 합계와 청구액을 모두
     * 비교하고, 하나라도 오르면 그 금액으로 사람의 확인을 기다린다. 오르지 않았으면 승인한 금액을 그대로 둔다. {@link #approvedShipping} 이 비어 있으면
     * 비교할 수 없으므로 부르는 쪽이 주문 합계를 읽게 한다.
     *
     * @param itemsKrw 화면에서 읽은, 배송비를 뺀 상품 금액
     * @param chargeKrw 거기서 화면에 적용된 포인트를 뺀 금액
     */
    public LastChoice compareItems(long itemsKrw, long chargeKrw) {
        requireComparable();
        long shipping = approvedShipping().orElseThrow(IllegalArgumentException::new);
        var observed = new Price(Math.addExact(itemsKrw, shipping), Math.addExact(chargeKrw, shipping));
        return raised(observed) ? changed(observed, true) : this;
    }


    /**
     * 승인한 금액에 든 배송비다. 금액에 배송비를 넣지 않았으면 0이다. 승인할 때 배송비를 읽지 못했으면 그때 읽은 합계, 상품 합계, 할인으로 셈한다. 그 셋이 다 있지 않거나, 사람이 배송비를 따로
     * 읽지 않은 오른 합계를 수락했으면 모른다.
     */
    public Optional<Long> approvedShipping() {
        if (acceptedTotal) {
            return Optional.empty();
        }
        if (terms.shippingKrw() != null || terms.orderTotalKrw() == null) {
            return Optional.of(Objects.requireNonNullElse(terms.shippingKrw(), 0L));
        }
        return terms.orderSubtotalKrw() == null || terms.discountKrw() == null ? Optional.empty()
            : Optional.of(terms.orderTotalKrw() - (terms.orderSubtotalKrw() - terms.discountKrw())).filter(shipping -> shipping >= 0);
    }


    /** 구매를 맡긴 선택이고, 답을 기다리거나 거절한 금액이 없는가. */
    private void requireComparable() {
        require("BUY".equals(intent) && (change == null || !change.pending() && !change.declined()));
    }


    /** 승인한 금액보다 합계나 청구액이 1원이라도 올랐는가. */
    private boolean raised(Price observed) {
        return observed.orderTotalKrw() > price.orderTotalKrw() || observed.chargeKrw() > price.chargeKrw();
    }


    /**
     * 결제하기 전에 주문 내역에서 찾을 금액이다. 오른 금액은 사람이 수락한 뒤에 그 금액으로 다시 확인하므로 아직 찾지 않는다.
     *
     * @param observed 제출하려는 주문서의 금액. 모르면 null 이고, 앞선 확인이 찾던 금액을 그대로 쓴다
     */
    public Price orderPrice(Price observed) {
        if (observed == null) {
            return orderCheck == null || orderCheck.price() == null ? current() : orderCheck.price();
        }
        return raised(observed) ? current() : observed;
    }


    /** 제출하려는 금액으로 내역을 확인했는가. 오른 금액은 먼저 사람에게 묻고, 수락하면 확인을 비우므로 여기서 막지 않는다. */
    public boolean checkedAt(Price observed) {
        return observed == null || raised(observed) || orderCheck != null && observed.equals(orderCheck.price());
    }


    /** 오른 금액을 수락하기 전에 시작한 실행인가. 그 실행이 화면을 다시 묶으면 수락을 받고 이어 가는 실행이 제출하지 못한다. */
    public boolean acceptedAfter(Instant startedAt) {
        return tab == null && change != null && !change.pending() && !change.declined() && resumeAt != null && startedAt.isBefore(resumeAt);
    }


    /** 오른 금액을 사람이 아직 확인하는 중인가. 확인을 받을 수 있는 기한까지만 참이다. */
    public boolean awaitingPrice(Instant now) {
        return change != null && change.pending() && now.isBefore(expiresAt);
    }


    /**
     * 수락하면 앞 실행의 화면 묶음을 비워, 이어 가는 실행이 주문서를 처음 읽을 때 다시 묶게 한다. 거절하면 묶음을 그대로 둔다. 답한 시각은 둘 다 남긴다. 확인
     * 카드를 띄운 실행이 아직 끝나지 않았어도 그 답을 받지 못한 실행으로 가려 한 번 이어 가기 위해서다.
     * 수락하면 주문 확인도 비운다. 앞선 확인은 오르기 전 금액과 대조해, 사람이 오른 금액으로 직접 낸 주문을 없다고 봤을 수 있다.
     */
    public LastChoice confirm(boolean accept, Instant now) {
        require(change != null && change.pending() && now.isBefore(expiresAt));
        return new LastChoice(revision + 1, expiresAt, optionsOpened, selection, null, terms, accept ? change.after() : price, intent,
            new Change(change.before(), change.after(), false, !accept, change.totalUnread()), now, accept ? null : tab, reopening, consents, null, accept, chosenAt, accept ? null : orderCheck, accept ? now : approvedAt, accept ? withTab() : pastTabs, accept ? !change.totalUnread() : acceptedTotal);
    }


    private static void link(String value, String name) {
        field(value != null && value.length() <= 2048 && https(value), name, LINK_RANGE);
    }


    private static boolean https(String value) {
        try {
            URI uri = new URI(value);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null;
        } catch (URISyntaxException ex) {
            return false;
        }
    }


    static void text(String value, String name) {
        field(value != null && !value.isBlank() && value.length() <= 200 && value.chars().noneMatch(Character::isISOControl), name, TEXT_RANGE);
    }


    private static String oneSpaced(String value) {
        return value.strip().replaceAll("\\s+", " ");
    }


    private static void givenText(String value, String name) {
        if (value != null) {
            text(value, name);
        }
    }


    private static void amount(Long value, String name) {
        field(value == null || value >= 0, name, AMOUNT_RANGE);
    }


    private static void field(boolean valid, String name, String accepted) {
        if (!valid) {
            throw new FieldMismatch(name, accepted);
        }
    }


    private static void require(boolean valid) {
        if (!valid) {
            throw new IllegalArgumentException("invalid purchase choice");
        }
    }
}
