package com.bifos.assistant.connector.offer.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.connector.offer.domain.LastChoice.Candidate;
import com.bifos.assistant.connector.offer.domain.LastChoice.Card;
import com.bifos.assistant.connector.offer.domain.LastChoice.Combination;
import com.bifos.assistant.connector.offer.domain.LastChoice.Listing;
import com.bifos.assistant.connector.offer.domain.LastChoice.Price;
import com.bifos.assistant.connector.offer.domain.LastChoice.Selection;
import com.bifos.assistant.connector.offer.domain.LastChoice.Terms;
import com.bifos.assistant.connector.offer.domain.LastChoice.Variant;
import com.bifos.assistant.connector.offer.domain.type.ConsentState;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class LastChoiceTest {
    private static final Instant NOW = Instant.parse("2026-12-14T00:00:00Z");
    private static final Card CARD = new Card(UUID.randomUUID(), "가족카드", "1234");
    private static final Listing LISTING = new Listing(1L, 2L, 3L, null, null, null, "BUY", 18900L, 2, List.of(
        new Candidate("cup", "컵", "가게", "https://example.com/product", null, null, 8000L, null, null, null, null, null, true, List.of(
            new Variant("blue", "색", "파랑", null, 500L, false), new Variant("red", "색", "빨강", null, 0L, true)))),
        null, List.of());
    /** 카드와 포인트에 상관없이 합계가 같은 주문이다. */
    private static final List<Combination> SAME = List.of(new Combination(null, 0L, 100L, 18900L, null), new Combination(null, null, 100L, 18900L, null));
    private static final Terms TERMS = new Terms(2000L, 100L, "집", true, 20000L, 18900L, true, List.of(CARD), true, 17000L, 18900L, 2, List.of("색 파랑"), null, null, null, SAME);


    private Selection item(long points, UUID card) {
        return new Selection("cup", List.of("blue"), 2, points, card);
    }


    private LastChoice ready() {
        var awaiting = LastChoice.open(NOW.plusSeconds(1800)).preview(LISTING, item(0, null), NOW);
        return awaiting.report(LISTING, awaiting.lookupId(), TERMS, NOW);
    }


    @Test
    @DisplayName("옵션 추가금과 수량, 배송비, 할인을 합산하고 포인트 일부와 전액을 구분한다")
    void points() {
        var ready = ready();
        assertThat(ready.price()).isEqualTo(new Price(18900, 18900));
        assertThat(ready.choose(LISTING, item(2000, CARD.id()), "BUY", NOW).price()).isEqualTo(new Price(18900, 16900));
        assertThat(ready.choose(LISTING, item(18900, null), "BUY", NOW).price()).isEqualTo(new Price(18900, 0));
        for (var invalid : List.of(item(18901, null), item(1000, null), item(0, UUID.randomUUID()), item(18900, CARD.id()))) {
            assertThatThrownBy(() -> ready.choose(LISTING, invalid, "BUY", NOW)).isInstanceOf(IllegalArgumentException.class);
        }
    }


    /** 금액을 모르는 회차다. */
    private static Candidate showtime(String id, String time, Long price, boolean available, Boolean noShipping, List<Variant> options, String group) {
        return new Candidate(id, "합성 영화", "극장 A", "https://example.com/" + id, null, null, price, null, noShipping, null, null, null, available, options, group, time, null);
    }


    private static Listing showtimes(LastChoice.Recommendation recommendation, LastChoice.Comparison... comparisons) {
        return new Listing(1L, 2L, 3L, null, null, null, "BUY", 30000L, 2, List.of(
            showtime("early", "09:20", null, true, true, List.of(), "극장 A, 화요일"),
            showtime("full", "11:50", null, false, true, List.of(), "극장 A, 화요일"),
            showtime("priced", "14:30", 12000L, true, true, List.of(), "극장 A, 화요일")), recommendation, List.of(comparisons));
    }


    private static LastChoice.Comparison compare(String candidate, Long total) {
        return new LastChoice.Comparison("합성 영화", "극장 A", null, null, null, total, null, null, null, null, candidate, null, null, null);
    }


    @Test
    @DisplayName("금액을 모르는 후보는 배송이 없는 예매에서 묶음과 시각을 알릴 때만 받고, 0원이나 쇼핑 상품은 모르는 금액으로 받지 않는다")
    void acceptsUnknownPriceOnlyForShowtimes() {
        assertThat(showtime("early", "09:20", null, true, true, List.of(), "극장 A, 화요일").priced()).isFalse();
        var seat = List.of(new Variant("a1", "좌석", "A1", null, 0L, false));
        List<ThrowingCallable> refused = List.of(
            () -> showtime("early", "09:20", 0L, true, true, List.of(), "극장 A, 화요일"),
            () -> showtime("early", "09:20", null, true, null, List.of(), "극장 A, 화요일"),
            () -> showtime("early", "09:20", null, true, true, List.of(), null),
            () -> showtime("early", null, null, true, true, List.of(), "극장 A, 화요일"),
            () -> showtime("early", "09:20", null, true, true, seat, "극장 A, 화요일"));
        assertThat(refused).allSatisfy(call -> assertThatThrownBy(call).isInstanceOf(LastChoice.FieldMismatch.class));
    }


    @Test
    @DisplayName("금액을 모르는 후보는 추천하거나 금액이 있는 비교로 가리킬 수 없고, 금액을 읽은 후보와 한 카드에 함께 담을 수 있다")
    void keepsUnknownPriceOutOfCalculation() {
        assertThatCode(() -> showtimes(new LastChoice.Recommendation("priced", List.of(), "시간이 맞는다"), compare("early", null), compare("priced", 24000L)).requireUnitPrices())
            .doesNotThrowAnyException();
        assertThatThrownBy(() -> showtimes(new LastChoice.Recommendation("early", List.of(), "가장 이르다"))).isInstanceOf(LastChoice.FieldMismatch.class);
        assertThatThrownBy(() -> showtimes(null, compare("early", 24000L))).isInstanceOf(LastChoice.FieldMismatch.class);
    }


    @Test
    @DisplayName("금액을 모르는 회차끼리만 묶음과 단추 글의 짝이 겹치지 않아야 하고, 묶음이 다르면 같은 시각도 받는다")
    void requiresDistinctSlots() {
        assertThatCode(() -> slots(showtime("a", "14:30 1관", null, true, true, List.of(), "극장 A, 화요일"), showtime("b", "14:30 2관", null, true, true, List.of(), "극장 A, 화요일"),
            showtime("c", "14:30 1관", null, true, true, List.of(), "극장 B, 화요일"), showtime("d", "14:30 1관", 12000L, true, true, List.of(), "극장 A, 화요일")).requireDistinctSlots())
                .doesNotThrowAnyException();
        var same = slots(showtime("a", "14:30", null, true, true, List.of(), "극장 A, 화요일"), showtime("b", "14:30", null, false, true, List.of(), "극장 A,  화요일"));
        assertThatThrownBy(same::requireDistinctSlots).isInstanceOf(LastChoice.FieldMismatch.class);
    }


    @TestFactory
    @DisplayName("회차 앞에 붙는 영화 이름은 웹과 같은 표를 따른다")
    Stream<DynamicTest> namesShowtimeLikeWeb() {
        return showtimeTable("cases").map(row -> DynamicTest.dynamicTest(row.get("name").asString(), () -> assertThat(
            titled("a", row.get("title").asString(), row.get("slotGroup").asString(), row.get("slotLabel").asString()).namedShowtime()).contains(row.get("handoff").asString())));
    }


    @TestFactory
    @DisplayName("단추 글이 같은 두 회차가 이름으로 구별될 때만 받는 것은 웹과 같은 표를 따른다")
    Stream<DynamicTest> distinguishesSlotsLikeWeb() {
        return showtimeTable("pairs").map(row -> DynamicTest.dynamicTest(row.get("name").asString(), () -> {
            String label = row.get("slotLabel").asString();
            var listing = slots(titled("a", row.get("titles").get(0).asString(), "극장 A, 화요일", label), titled("b", row.get("titles").get(1).asString(), "극장 A, 화요일", label));
            if (row.get("distinct").asBoolean()) {
                assertThatCode(listing::requireDistinctSlots).doesNotThrowAnyException();
            } else {
                assertThatThrownBy(listing::requireDistinctSlots).isInstanceOf(LastChoice.FieldMismatch.class);
            }
        }));
    }


    private static Stream<JsonNode> showtimeTable(String part) {
        try {
            return JsonMapper.builder().build().readTree(Files.readString(Path.of("../test/fixtures/showtime-names.json"))).get(part).valueStream();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }


    private static Candidate titled(String id, String title, String group, String label) {
        return new Candidate(id, title, "극장 A", "https://example.com/a", null, null, null, null, true, null, null, null, true, List.of(), group, label, null);
    }


    @Test
    @DisplayName("회차가 없는 상품에는 이름만 따로 주지 않는다")
    void namesNothingWithoutShowtime() {
        assertThat(showtime("a", null, 12000L, true, true, List.of(), null).namedShowtime()).isEmpty();
    }


    private static Listing slots(Candidate... rows) {
        return new Listing(1L, 2L, 3L, null, null, null, "BUY", null, 2, List.of(rows), null, List.of());
    }


    @Test
    @DisplayName("금액을 모르는 후보를 고른 답은 어떤 조건을 보고해도 승인할 금액이 생기지 않고 구매나 주문서 준비를 맡기지 못한다")
    void unknownPriceNeverBecomesApproval() {
        var listing = showtimes(null);
        var open = LastChoice.open(NOW.plusSeconds(1800));
        var early = new Selection("early", List.of(), 2, 0, null);
        assertThatThrownBy(() -> open.preview(listing, new Selection("full", List.of(), 2, 0, null), NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> open.preview(listing, new Selection("early", List.of(), 2, 1000, null), NOW)).isInstanceOf(IllegalArgumentException.class);
        var picked = open.preview(listing, early, NOW);
        assertThat(picked.intent()).isNull();
        assertThat(picked.price()).isNull();
        var full = new Terms(0L, 0L, null, false, null, null, true, List.of(CARD), true, 24000L, 24000L, 2, List.of(), null, null, null,
            List.of(new Combination(null, 0L, 0L, 24000L, null)));
        assertThatThrownBy(() -> picked.report(listing, picked.lookupId(), full, NOW)).isInstanceOf(IllegalArgumentException.class);
        var unread = picked.report(listing, picked.lookupId(), new Terms(0L, 0L, null, false, null, null, true, List.of(CARD), false, 24000L, 24000L, 2, List.of(), "좌석을 읽지 못함"), NOW);
        assertThat(unread.price()).isNull();
        // 저장된 조건이 어떤 값이든 금액을 모르는 후보면 맡기지 못한다
        var forged = new LastChoice(9, NOW.plusSeconds(1800), false, early, null, full, new Price(24000, 24000), null, null, null, null, false, List.of(), null, false, null, null, null, null, null);
        for (var choice : List.of(picked, unread, forged)) {
            assertThat(choice.selectable(listing)).isFalse();
            for (String intent : List.of("BUY", "PREPARE")) {
                assertThatThrownBy(() -> choice.choose(listing, new Selection("early", List.of(), 2, 0, CARD.id()), intent, NOW)).isInstanceOf(IllegalArgumentException.class);
            }
        }
    }


    @Test
    @DisplayName("옵션이 여러 개이면 후보만 펼쳐서는 미리 읽거나 주문을 확정할 수 없다")
    void options() {
        var open = LastChoice.open(NOW.plusSeconds(1800));
        var options = open.preview(LISTING, new Selection("cup", List.of(), 1, 0, null), NOW);
        var later = open.preview(LISTING, new Selection("cup", List.of(), 1, 0, null), NOW.plusSeconds(600));
        assertThat(later.expiresAt()).isEqualTo(NOW.plusSeconds(2400));
        assertThat(later.preview(LISTING, item(0, null), NOW.plusSeconds(900)).expiresAt()).isEqualTo(later.expiresAt());
        assertThat(options.lookupId()).isNull();
        assertThat(options.selectable(LISTING)).isFalse();
        assertThat(options.preview(LISTING, item(0, null), NOW).lookupId()).isNotNull();
    }


    @Test
    @DisplayName("유일한 옵션의 추가 금액을 모르면 미리 읽을 수 없고 확인한 0원 옵션은 바로 미리 읽는다")
    void missingOptionPrice() {
        var unknown = new Variant("plain", "구성", "플레인 20병", null, null, false);
        var known = new Variant("plain", "구성", "플레인 20병", null, 0L, false);
        var open = LastChoice.open(NOW.plusSeconds(1800));
        var selection = new Selection("water", List.of(), 1, 0, null);
        var uncertain = new Candidate("water", "탄산수", "가게", "https://example.com/water", null, null, 12900, 0L, null, null, null, null, true, List.of(unknown));
        var verified = new Candidate("water", "탄산수", "가게", "https://example.com/water", null, null, 12900, 0L, null, null, null, null, true, List.of(known));
        var uncertainListing = new Listing(1L, 2L, 3L, null, null, null, "BUY", null, 1, List.of(uncertain), null, List.of());
        var verifiedListing = new Listing(1L, 2L, 3L, null, null, null, "BUY", null, 1, List.of(verified), null, List.of());

        assertThat(uncertain.selectableOptions()).isFalse();
        assertThatThrownBy(() -> open.preview(uncertainListing, selection, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThat(verified.selectableOptions()).isTrue();
        assertThat(open.preview(verifiedListing, selection, NOW).lookupId()).isNotNull();
    }


    @Test
    @DisplayName("옵션 없는 후보를 먼저 살펴봐도 별도 옵션 단계를 처음 연 때부터 30분이며 다시 열어도 연장하지 않는다")
    void firstOptionStepSetsDeadlineOnce() {
        var plain = new Candidate("plain", "무지 컵", "가게", "https://example.com/plain", null, null, 8000, null, null, null, null, null, true, List.of());
        var listing = new Listing(1L, 2L, 3L, null, null, null, "BUY", null, 1, List.of(plain, LISTING.candidates().getFirst()), null, List.of());
        var noOptions = new Selection("plain", List.of(), 1, 0, null);
        var expand = new Selection("cup", List.of(), 1, 0, null);
        var first = LastChoice.open(NOW.plusSeconds(1800)).preview(listing, noOptions, NOW.plusSeconds(100));
        assertThat(first.expiresAt()).isEqualTo(NOW.plusSeconds(1800));
        var options = first.preview(listing, expand, NOW.plusSeconds(600));
        assertThat(options.expiresAt()).isEqualTo(NOW.plusSeconds(2400));
        var read = options.preview(listing, item(0, null), NOW.plusSeconds(800));
        var ready = read.report(listing, read.lookupId(), TERMS, NOW.plusSeconds(900));
        var other = ready.preview(listing, noOptions, NOW.plusSeconds(1000));
        assertThat(other.preview(listing, expand, NOW.plusSeconds(1100)).expiresAt()).isEqualTo(options.expiresAt());
    }


    @Test
    @DisplayName("지난 조회와 만료된 선택, 품절 옵션, 다른 상품과 예산 초과 조합은 허용하지 않는다")
    void stale() {
        var ready = ready();
        var read = ready.preview(LISTING, item(0, null), NOW);
        assertThatThrownBy(() -> read.report(LISTING, UUID.randomUUID(), TERMS, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ready.choose(LISTING, item(0, CARD.id()), "BUY", ready.expiresAt())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ready.preview(LISTING, new Selection("cup", List.of("red"), 1, 0, null), NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ready.choose(LISTING, new Selection("other", List.of("blue"), 2, 0, CARD.id()), "BUY", NOW)).isInstanceOf(IllegalArgumentException.class);
        var over = read.report(LISTING, read.lookupId(), new Terms(2000L, 0L, "집", true, 20000L, 19000L, true, List.of(CARD), true, 17000L, 19000L, 2, List.of("색 파랑"), null, null, null,
            List.of(new Combination(null, 0L, 0L, 19000L, null))), NOW);
        assertThat(over.selectable(LISTING)).isFalse();
    }


    @Test
    @DisplayName("할인된 후보가와 주문서의 할인 전 금액이 다르면 실제 주문 합계를 표시하고 이중 차감하지 않는다")
    void usesActualOrderTotal() {
        var listing = new Listing(1L, 2L, 3L, null, null, null, "BUY", null, 1, List.of(
            new Candidate("water", "탄산수", "가게", "https://example.com/water", null, null, 9400L, 0L, null, null, null, null, true, List.of())), null, List.of());
        var selection = new Selection("water", List.of(), 1, 0, null);
        var waiting = LastChoice.open(NOW.plusSeconds(1800)).preview(listing, selection, NOW);
        var report = new Terms(0L, 2600L, "집", true, null, 0L, true, List.of(CARD), true, 12000L, 9400L, 1, List.of(), null);
        assertThat(waiting.report(listing, waiting.lookupId(), report, NOW).price()).isEqualTo(new Price(9400, 9400));
        assertThatThrownBy(() -> new Terms(0L, 2600L, "집", true, null, 0L, true, List.of(CARD), true, 9400L, 9400L, 1, List.of(), null))
            .isInstanceOf(IllegalArgumentException.class);
        var previous = new Terms(0L, 2600L, "집", true, null, 0L, true, List.of(CARD), false, null, null, null, null, null);
        var unread = waiting.report(listing, waiting.lookupId(), previous, NOW);
        assertThat(unread.selectable(listing)).isFalse();
        assertThat(unread.price()).isNull();
        assertThatThrownBy(() -> unread.preview(listing, new Selection("water", List.of(), 1, 0, CARD.id()), NOW))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(unread.preview(listing, selection, NOW).lookupId()).isNotNull();
    }


    @Test
    @DisplayName("주문 합계가 맞아도 고른 두 개가 아닌 한 개나 다른 옵션으로 보고하면 결제 가능한 조건이 되지 않는다")
    void requiresMatchingConfiguration() {
        var reading = LastChoice.open(NOW.plusSeconds(1800)).preview(LISTING, item(0, null), NOW);
        var wrongQuantity = new Terms(2000L, 100L, "집", true, 20000L, 18900L, true, List.of(CARD), true, 17000L, 18900L, 1, List.of("색 파랑"), null);
        var wrongOptions = new Terms(2000L, 100L, "집", true, 20000L, 18900L, true, List.of(CARD), true, 17000L, 18900L, 2, List.of("색 빨강"), null);
        assertThatThrownBy(() -> reading.report(LISTING, reading.lookupId(), wrongQuantity, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> reading.report(LISTING, reading.lookupId(), wrongOptions, NOW)).isInstanceOf(IllegalArgumentException.class);
        var ready = reading.report(LISTING, reading.lookupId(), TERMS, NOW);
        assertThat(ready.selectable(LISTING)).isTrue();
        var oldTerms = new Terms(2000L, 100L, "집", true, 20000L, 18900L, true, List.of(CARD), true, 17000L, 18900L, null, null, null);
        var oldReady = new LastChoice(ready.revision(), ready.expiresAt(), ready.optionsOpened(), ready.selection(), null, oldTerms,
            ready.price(), null, null, null, null, false, null, null, null, null, null, null, null, null);
        assertThat(oldReady.selectable(LISTING)).isFalse();
        assertThat(oldReady.preview(LISTING, item(0, null), NOW).lookupId()).isNotNull();
    }


    @Test
    @DisplayName("비교 후보의 확인 적립이 결제 예상액보다 크면 잘못된 체감가를 카드에 올리지 않는다")
    void rejectsRewardBeyondTotal() {
        assertThatThrownBy(() -> new LastChoice.Comparison("컵", "가게", "한 개", 1, "개", 1000L, 1001L, null, null, null, null, null, null, null))
            .isInstanceOf(IllegalArgumentException.class);
    }


    @Test
    @DisplayName("주문 합계가 없는 화면에서는 승인한 금액에서 배송비를 뺀 값과 비교하고, 오르면 읽은 배송비를 더한 금액으로 한 번만 다시 묻는다")
    void comparesItemsWithoutTotal() {
        var chosen = ready().choose(LISTING, item(0, CARD.id()), "BUY", NOW);
        long shipping = chosen.terms().shippingKrw();
        long approved = chosen.price().orderTotalKrw() - shipping;
        assertThat(chosen.compareItems(approved, approved)).isSameAs(chosen);
        assertThat(chosen.compareItems(approved - 1, approved - 1)).as("내린 금액은 묻지 않는다").isSameAs(chosen);

        long undiscounted = chosen.terms().orderSubtotalKrw();
        assertThat(undiscounted).isGreaterThan(approved);
        var raised = chosen.compareItems(undiscounted, undiscounted);
        assertThat(raised.change().pending()).isTrue();
        assertThat(raised.change().after()).isEqualTo(new Price(undiscounted + shipping, undiscounted + shipping));
        assertThatThrownBy(() -> raised.compareItems(approved, approved)).as("답을 기다리는 동안").isInstanceOf(IllegalArgumentException.class);
        var accepted = raised.confirm(true, NOW);
        assertThat(accepted.compareItems(undiscounted, undiscounted)).isSameAs(accepted);
        assertThat(accepted.compareItems(undiscounted + 1, undiscounted + 1).change().pending()).isTrue();
    }


    /** 상품 합계 17,000원에서 읽은 만큼만 준 조건이다. 배송비는 읽지 못했다. */
    private LastChoice approvedWithoutShipping(Long subtotal, Long discount, Long total) {
        return reported(LISTING, new Terms(null, discount, "집", false, null, null, true, List.of(CARD), false, subtotal, total, 2, List.of("색 파랑"), "배송비를 읽지 못했어요"))
            .choose(LISTING, item(0, CARD.id()), "BUY", NOW);
    }


    @Test
    @DisplayName("배송비를 읽지 못하고 합계로 승인했으면 승인할 때 읽은 상품 금액과 비교한다. 할인이 줄어도 다시 묻고, 늘면 묻지 않는다")
    void comparesItemsWithReadSubtotal() {
        var chosen = approvedWithoutShipping(17000L, 1000L, 18500L);
        assertThat(chosen.approvedShipping()).contains(2500L);
        assertThat(chosen.compareItems(16000, 16000)).as("그대로").isSameAs(chosen);
        assertThat(chosen.compareItems(15500, 15500)).as("할인이 늘었다").isSameAs(chosen);
        assertThat(chosen.compareItems(16001, 16001).change().pending()).as("상품 금액이 1원 올랐다").isTrue();

        var undiscounted = chosen.compareItems(17000, 17000);
        assertThat(undiscounted.change()).as("할인만 없어졌다").isEqualTo(new LastChoice.Change(new Price(18500, 18500), new Price(19500, 19500), true, false, true));
        var accepted = undiscounted.confirm(true, NOW);
        assertThat(accepted.compareItems(17000, 17000)).as("수락한 뒤에도 같은 기준이다").isSameAs(accepted);
        assertThat(accepted.compareItems(17001, 17001).change().pending()).isTrue();
    }


    @Test
    @DisplayName("승인한 금액에 든 배송비를 셈할 수 없으면 상품 금액으로 비교하지 않고, 주문 합계로만 비교한다")
    void refusesItemsWithUnknownShipping() {
        for (var chosen : List.of(approvedWithoutShipping(null, null, 18500L), approvedWithoutShipping(17000L, null, 18500L), approvedWithoutShipping(null, 1000L, 18500L),
            approvedWithoutShipping(17000L, 0L, 16500L))) {
            assertThat(chosen.approvedShipping()).as(chosen.terms().toString()).isEmpty();
            assertThatThrownBy(() -> chosen.compareItems(1, 1)).isInstanceOf(IllegalArgumentException.class);
            assertThat(chosen.compare(chosen.price())).isSameAs(chosen);
            long approved = chosen.price().orderTotalKrw();
            assertThat(chosen.compareItemsOnly(approved, approved)).as("주문서만 여는 단추면 상품 금액만 본다").isSameAs(chosen);
            assertThat(chosen.compareItemsOnly(approved + 1, approved + 1).change()).as("상품 금액만으로 이미 넘었다")
                .satisfies(change -> assertThat(change.pending() && change.totalUnread()).isTrue());
        }
        assertThat(approvedWithoutShipping(17000L, null, null).approvedShipping()).as("승인한 금액에 배송비를 넣지 않았다").contains(0L);
    }


    @Test
    @DisplayName("화면에서 읽은 오른 합계를 수락한 뒤에는 이어 가거나 다시 열어도 상품 금액으로 비교하지 않고, 수락한 합계를 다시 묻지 않는다")
    void forgetsShippingAfterAcceptedTotal() {
        var chosen = ready().choose(LISTING, item(0, CARD.id()), "BUY", NOW);
        assertThat(chosen.approvedShipping()).contains(2000L);
        assertThat(chosen.compare(new Price(18400, 18400)).approvedShipping()).as("내린 합계는 기준을 바꾸지 않는다").contains(2000L);

        var raised = chosen.compare(new Price(19900, 19900));
        assertThat(raised.confirm(false, NOW).approvedShipping()).as("거절").contains(2000L);
        var accepted = raised.confirm(true, NOW);
        for (var next : List.of(accepted, accepted.consumed(), accepted.prepareAgain(NOW, true), accepted.reopen(NOW, NOW.plusSeconds(60), null),
            accepted.compare(new Price(19000, 19000)))) {
            assertThat(next.approvedShipping()).isEmpty();
            assertThatThrownBy(() -> next.compareItems(1, 1)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(accepted.compare(new Price(19900, 19900))).isSameAs(accepted);
        assertThat(accepted.compare(new Price(19901, 19901)).change().pending()).isTrue();

        var items = accepted.compareItemsOnly(20000, 20000).confirm(true, NOW);
        assertThat(items.price()).as("배송비를 더하지 않은 금액").isEqualTo(new Price(20000, 20000));
        assertThat(items.approvedShipping()).as("상품 금액만으로 오른 금액을 수락해도 배송비는 모른다").isEmpty();
        assertThat(items.compareItemsOnly(20000, 20000)).as("수락한 금액은 다시 묻지 않는다").isSameAs(items);
    }


    @Test
    @DisplayName("포인트를 쓰기로 한 승인은 주문 합계가 없는 화면에서도 청구액을 함께 비교해, 포인트가 적용되지 않았으면 다시 묻는다")
    void comparesChargeWithoutTotal() {
        var chosen = ready().choose(LISTING, item(2000, CARD.id()), "BUY", NOW);
        long approved = chosen.price().orderTotalKrw() - chosen.terms().shippingKrw();
        assertThat(chosen.compareItems(approved, approved - 2000)).isSameAs(chosen);

        var unapplied = chosen.compareItems(approved, approved);
        assertThat(unapplied.change().pending()).isTrue();
        assertThat(unapplied.change().after()).isEqualTo(new Price(chosen.price().orderTotalKrw(), chosen.price().orderTotalKrw()));
    }


    @Test
    @DisplayName("오른 금액은 그때 본 금액만 수락하며 더 오르면 다시 확인하고, 내린 금액은 확인 없이 기록만 한다")
    void increase() {
        var chosen = ready().choose(LISTING, item(2000, CARD.id()), "BUY", NOW);
        var raised = chosen.compare(new Price(19400, 17400));
        assertThat(raised.change().pending()).isTrue();
        assertThat(raised.confirm(false, NOW).change().declined()).isTrue();
        var accepted = raised.confirm(true, NOW);
        assertThat(accepted.price()).isEqualTo(new Price(19400, 17400));
        assertThatThrownBy(() -> accepted.confirm(true, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThat(accepted.compare(new Price(19500, 17500)).change().pending()).isTrue();
        assertThat(accepted.compare(new Price(19400, 17400))).isSameAs(accepted);
        var lower = chosen.compare(new Price(18400, 16400));
        assertThat(lower.change()).isEqualTo(new LastChoice.Change(chosen.price(), new Price(18400, 16400), false, false, false));
    }


    @Test
    @DisplayName("금액이 내렸다가 승인한 금액으로 돌아오면 묻지 않고, 승인한 금액을 1원이라도 넘으면 앞 금액과 상관없이 승인한 금액과 견주어 묻는다")
    void loweredPriceKeepsApprovedBaseline() {
        var chosen = ready().choose(LISTING, item(2000, CARD.id()), "BUY", NOW);
        var lower = chosen.compare(new Price(18400, 16400));
        assertThat(lower.price()).as("승인한 금액").isEqualTo(new Price(18900, 16900));
        assertThat(lower.current()).as("카드에 보일 금액").isEqualTo(new Price(18400, 16400));
        assertThat(lower.compare(new Price(18400, 16400))).isSameAs(lower);
        var back = lower.compare(new Price(18900, 16900));
        assertThat(back.change()).isEqualTo(new LastChoice.Change(new Price(18400, 16400), new Price(18900, 16900), false, false, false));
        for (var before : List.of(lower, back)) {
            var raised = before.compare(new Price(18901, 16901));
            assertThat(raised.change()).isEqualTo(new LastChoice.Change(new Price(18900, 16900), new Price(18901, 16901), true, false, false));
            assertThat(raised.current()).isEqualTo(new Price(18900, 16900));
        }
    }


    @ParameterizedTest(name = "주문 합계 {0}원, 청구액 {1}원")
    @CsvSource({"18901, 16900", "18900, 16901", "18901, 16901", "18800, 16901"})
    @DisplayName("승인한 주문 합계 18,900원과 청구액 16,900원 가운데 하나라도 1원 오르면 확인을 기다리고 승인한 금액을 바꾸지 않는다")
    void asksWhenEitherAmountRises(long total, long charge) {
        var chosen = ready().choose(LISTING, item(2000, CARD.id()), "BUY", NOW);
        assertThat(chosen.price()).isEqualTo(new Price(18900, 16900));
        var raised = chosen.compare(new Price(total, charge));
        assertThat(raised.change().pending()).isTrue();
        assertThat(raised.price()).isEqualTo(chosen.price());
        assertThatThrownBy(() -> raised.compare(new Price(total, charge))).isInstanceOf(IllegalArgumentException.class);
    }


    @Test
    @DisplayName("조건 조회, 마지막 선택, 오른 금액의 수락만 사람이 이어 가게 한 것이고, 서버가 금액을 대조하거나 다시 준비시키면 사람이 누른 것으로 보지 않는다")
    void remembersWhoResumed() {
        var tab = new LastChoice.Tab(NOW, "TAB1", "TAB1", "document", false, 1);
        var preview = LastChoice.open(NOW.plusSeconds(1800)).preview(LISTING, item(0, null), NOW);
        assertThat(LastChoice.open(NOW.plusSeconds(1800)).pickedByPerson()).isFalse();
        assertThat(preview.pickedByPerson()).as("조건 조회").isTrue();
        assertThat(preview.withConsents(List.of()).pickedByPerson()).as("동의 기록만 바꿈").isTrue();
        assertThat(ready().pickedByPerson()).as("비서의 조건 보고").isFalse();
        var unread = preview.report(LISTING, preview.lookupId(),
            new Terms(null, null, "집", true, null, 0L, true, List.of(CARD), false, null, null, null, null, null), NOW);
        assertThat(unread.readAgain(NOW).pickedByPerson()).as("로그인 카드가 떠 서버가 조회를 다시 엶").isFalse();
        var chosen = ready().choose(LISTING, item(2000, CARD.id()), "BUY", NOW);
        assertThat(chosen.pickedByPerson()).as("마지막 선택").isTrue();
        assertThat(chosen.withTab(tab).pickedByPerson()).as("화면을 묶음").isTrue();

        assertThat(chosen.prepareAgain(NOW, false).pickedByPerson()).as("화면을 묶기 전에 다시 준비").isFalse();
        assertThat(chosen.reopen(NOW, NOW.plusSeconds(600), null).pickedByPerson()).as("인증이 만료돼 다시 준비").isFalse();
        var raised = chosen.withTab(tab).compare(new Price(19400, 17400));
        assertThat(raised.pickedByPerson()).as("서버의 금액 대조").isFalse();
        assertThat(raised.confirm(false, NOW).pickedByPerson()).as("오른 금액 거절").isFalse();
        var accepted = raised.confirm(true, NOW);
        assertThat(accepted.pickedByPerson()).as("오른 금액 수락").isTrue();
        assertThat(accepted.consumed().pickedByPerson()).as("제출에 씀").isFalse();
        assertThat(accepted.prepareAgain(NOW, false).pickedByPerson()).as("금액이 바뀐 뒤 보내지 못해 다시 준비").isFalse();
        assertThat(accepted.reopen(NOW, NOW.plusSeconds(600), null).pickedByPerson()).as("금액이 바뀐 뒤 인증이 만료됨").isFalse();
    }


    @Test
    @DisplayName("자리 번호를 저장하기 전에 화면을 묶은 구매 카드도 다시 읽을 수 있다")
    void readsOlderTabWithoutSeatNumber() {
        var choice = ready().choose(LISTING, item(2000, CARD.id()), "BUY", NOW)
            .withTab(new LastChoice.Tab(NOW, "TAB1", "TAB1", "document", false, 1));
        var mapper = JsonMapper.builder().build();
        ObjectNode saved = mapper.valueToTree(choice);
        ((ObjectNode)saved.path("tab")).remove("seatNo");

        var restored = mapper.treeToValue(saved, LastChoice.class);

        assertThat(restored.tab().seatNo()).isNull();
        assertThat(restored.tab().current()).isEqualTo("TAB1");
    }


    @Test
    @DisplayName("누가 이어 가게 했는지 적은 값은 저장했다 읽어도 같고, 그 값이 없던 카드는 읽히되 사람이 누른 것으로 보지 않는다")
    void readsWhoResumed() {
        var json = JsonMapper.builder().build();
        var chosen = ready().choose(LISTING, item(2000, CARD.id()), "BUY", NOW);
        var saved = (ObjectNode)json.readTree(json.writeValueAsString(chosen));
        assertThat(json.treeToValue(saved, LastChoice.class)).isEqualTo(chosen);
        saved.remove("pickedByPerson");
        assertThat(json.treeToValue(saved, LastChoice.class).pickedByPerson()).isFalse();
    }


    @Test
    @DisplayName("구매를 누른 시각은 마지막 선택에서만 정해지고 오른 금액의 수락과 다시 준비, 제출에는 바뀌지 않으며, 그 칸이 없던 카드에서는 비어 있다")
    void keepsWhenPurchaseWasChosen() {
        var later = NOW.plusSeconds(60);
        assertThat(ready().chosenAt()).as("조건 보고까지").isNull();
        var chosen = ready().choose(LISTING, item(2000, CARD.id()), "BUY", NOW);
        assertThat(chosen.chosenAt()).isEqualTo(NOW);
        var accepted = chosen.compare(new Price(19400, 17400)).confirm(true, later);
        assertThat(accepted.resumeAt()).isEqualTo(later);
        assertThat(accepted.chosenAt()).as("오른 금액 수락").isEqualTo(NOW);
        assertThat(accepted.consumed().chosenAt()).as("제출에 씀").isEqualTo(NOW);
        assertThat(accepted.prepareAgain(later, false).chosenAt()).as("다시 준비").isEqualTo(NOW);
        assertThat(accepted.reopen(later, later.plusSeconds(600), null).chosenAt()).as("인증 만료").isEqualTo(NOW);
        assertThat(accepted.withConsents(List.of()).withTab(null).chosenAt()).as("동의와 화면").isEqualTo(NOW);

        var json = JsonMapper.builder().build();
        var saved = (ObjectNode)json.readTree(json.writeValueAsString(chosen));
        saved.remove("chosenAt");
        assertThat(json.treeToValue(saved, LastChoice.class).chosenAt()).isNull();
    }


    @Test
    @DisplayName("선택 기한 막바지에 맡겨도 맡긴 때부터 30분 동안 금액 확인과 제출을 받고, 기한이 넉넉하면 앞당기지 않는다")
    void chooseLeavesCheckoutWindow() {
        // 기한 30분 가운데 29분에 맡긴다. 이전에는 1분 뒤 금액 확인과 제출이 기한 지남으로 거절됐다.
        var late = NOW.plusSeconds(29 * 60);
        var chosen = ready().choose(LISTING, item(2000, CARD.id()), "BUY", late);
        assertThat(chosen.expiresAt()).isEqualTo(late.plus(LastChoice.CHECKOUT_WINDOW));
        var raised = chosen.compare(new Price(19400, 17400));
        var afterOldDeadline = NOW.plusSeconds(31 * 60);
        assertThat(raised.confirm(true, afterOldDeadline).price()).isEqualTo(new Price(19400, 17400));
        assertThatThrownBy(() -> raised.confirm(true, late.plus(LastChoice.CHECKOUT_WINDOW)))
            .isInstanceOf(IllegalArgumentException.class);

        // 처음 기한이 맡긴 때부터 30분보다 늦으면 그대로 둔다.
        var roomy = LastChoice.open(NOW.plusSeconds(3600)).preview(LISTING, item(0, null), NOW);
        var roomyReady = roomy.report(LISTING, roomy.lookupId(), TERMS, NOW);
        assertThat(roomyReady.choose(LISTING, item(0, CARD.id()), "BUY", NOW).expiresAt()).isEqualTo(NOW.plusSeconds(3600));
    }


    private static Terms with(List<LastChoice.Reward> rewards, LastChoice.Preferred preferred) {
        return new Terms(2000L, 100L, "집", true, 20000L, 5000L, true, List.of(CARD), true, 17000L, 18900L, 2, List.of("색 파랑"), null, rewards, preferred, SAME);
    }


    private LastChoice reported(Listing listing, Terms terms) {
        var reading = LastChoice.open(NOW.plusSeconds(1800)).preview(listing, item(0, null), NOW);
        return reading.report(listing, reading.lookupId(), terms, NOW);
    }


    @Test
    @DisplayName("비서가 정한 카드와 포인트를 미리 채우지만 사람이 고르기 전에는 구매 의사가 없다")
    void fillsPreferredWithoutChoosing() {
        var ready = reported(LISTING, with(null, new LastChoice.Preferred(CARD.id(), 5000L, "늘 쓰는 카드예요", false)));
        assertThat(ready.selection()).isEqualTo(item(5000, CARD.id()));
        assertThat(ready.price()).isEqualTo(new Price(18900, 18900));
        assertThat(ready.intent()).isNull();
        assertThat(ready.terms().preferred().reason()).isEqualTo("늘 쓰는 카드예요");
        assertThat(ready.choose(LISTING, item(0, CARD.id()), "BUY", NOW).price()).isEqualTo(new Price(18900, 18900));
    }


    @Test
    @DisplayName("한도를 넘는 포인트와 목록에 없는 카드는 그 값과 고른 까닭만 비우고 조회는 완료로 받는다")
    void dropsOnlyInvalidDefaults() {
        var overPoints = reported(LISTING, with(null, new LastChoice.Preferred(CARD.id(), 5001L, "포인트를 모두 써요", false)));
        assertThat(overPoints.selection()).isEqualTo(item(0, CARD.id()));
        assertThat(overPoints.terms().preferred().reason()).isNull();
        assertThat(overPoints.selectable(LISTING)).isTrue();

        var unknownCard = reported(LISTING, with(null, new LastChoice.Preferred(UUID.randomUUID(), 3000L, "늘 쓰는 카드예요", false)));
        assertThat(unknownCard.selection()).isEqualTo(item(3000, null));
        assertThat(unknownCard.terms().preferred()).isEqualTo(new LastChoice.Preferred(null, 3000L, null, true));
        assertThat(unknownCard.selectable(LISTING)).isTrue();
    }


    @Test
    @DisplayName("카드를 비워 두라는 표시가 카드보다 먼저이고, 포인트로 전액을 내면 카드와 카드를 고른 까닭을 비운다")
    void leavesCardEmpty() {
        var undecided = reported(LISTING, with(null, new LastChoice.Preferred(CARD.id(), 0L, "기억이 서로 달라요", true)));
        assertThat(undecided.selection().cardId()).isNull();
        assertThat(undecided.terms().preferred().reason()).isEqualTo("기억이 서로 달라요");

        var reading = LastChoice.open(NOW.plusSeconds(1800)).preview(LISTING, item(0, null), NOW);
        var all = new Terms(2000L, 100L, "집", true, 20000L, 18900L, true, List.of(CARD), true, 17000L, 18900L, 2, List.of("색 파랑"), null, null,
            new LastChoice.Preferred(CARD.id(), 18900L, "늘 쓰는 카드예요", false), SAME);
        var paid = reading.report(LISTING, reading.lookupId(), all, NOW);
        assertThat(paid.selection()).isEqualTo(item(18900, null));
        assertThat(paid.terms().preferred()).isEqualTo(new LastChoice.Preferred(null, 18900L, null, false));
        assertThat(paid.choose(LISTING, paid.selection(), "BUY", NOW).price()).isEqualTo(new Price(18900, 0));
    }


    @Test
    @DisplayName("주문서 준비만 맡긴 카드에는 기본 카드와 포인트를 채우지 않아 그대로 준비를 맡길 수 있다")
    void preparationIgnoresPreferred() {
        var listing = new Listing(1L, 2L, 3L, null, null, null, "PREPARE", 18900L, 2, LISTING.candidates(), null, List.of());
        var ready = reported(listing, with(null, new LastChoice.Preferred(CARD.id(), 5000L, "늘 쓰는 카드예요", true)));
        assertThat(ready.selection()).isEqualTo(item(0, null));
        assertThat(ready.terms().preferred()).isNull();
        assertThat(ready.choose(listing, ready.selection(), "PREPARE", NOW).intent()).isEqualTo("PREPARE");
    }


    @Test
    @DisplayName("주문 합계를 확인하지 못한 조회에는 기본값과 적립을 채우지 않는다")
    void unreadTotalHasNoDefaults() {
        var terms = new Terms(null, null, "집", true, 20000L, 5000L, true, List.of(CARD), false, null, null, 2, List.of("색 파랑"), "합계를 읽지 못했어요",
            List.of(new LastChoice.Reward(null, 0, 100L, null, null)), new LastChoice.Preferred(CARD.id(), 5000L, "늘 쓰는 카드예요", false), SAME);
        var unread = reported(LISTING, terms);
        assertThat(unread.selection()).isEqualTo(item(0, null));
        assertThat(unread.terms().rewards()).isEmpty();
        assertThat(unread.terms().preferred()).isNull();
        assertThat(unread.terms().combinations()).isEmpty();
    }


    /** 상품 화면에서 상품 합계와 수량만 읽었다. 배송비, 주문 합계, 결제수단은 모른다. */
    private static Terms part(Long subtotal, Integer quantity, List<String> options, List<Card> cards) {
        return new Terms(null, null, null, false, null, null, !cards.isEmpty(), cards, false, subtotal, null, quantity, options, "주문서를 열지 못했어요");
    }


    @Test
    @DisplayName("합계와 결제수단을 읽지 못해도 읽은 금액으로 구매를 맡기고, 승인할 때 모르던 값이 붙어도 그 금액을 넘지 않으면 다시 묻지 않는다")
    void approvesPartlyReadPrice() {
        var read = reported(LISTING, part(17000L, 2, null, List.of()));
        assertThat(read.selectable(LISTING)).isTrue();
        assertThat(read.price()).isEqualTo(new Price(17000, 17000));
        assertThatThrownBy(() -> read.choose(LISTING, item(1000, null), "BUY", NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> read.choose(LISTING, item(0, CARD.id()), "BUY", NOW)).isInstanceOf(IllegalArgumentException.class);

        var chosen = read.choose(LISTING, item(0, null), "BUY", NOW);
        assertThat(chosen.approvedAt()).isEqualTo(NOW);
        assertThat(chosen.compare(new Price(17000, 17000))).isSameAs(chosen);
        assertThat(chosen.compare(new Price(16000, 15000)).change().pending()).isFalse();
        assertThat(chosen.compare(new Price(17001, 17001)).change().pending()).isTrue();
    }


    @Test
    @DisplayName("다 읽지 못한 조건에서도 읽은 배송비와 할인은 금액에 넣고, 읽은 카드가 있으면 그 카드를 골라야 맡긴다")
    void partlyReadKeepsKnownValues() {
        var read = reported(LISTING, new Terms(2000L, 1000L, "집", true, 20000L, 18000L, true, List.of(CARD), false, 17000L, null, 2, List.of("색 파랑"), null, null,
            new LastChoice.Preferred(CARD.id(), 5000L, "늘 쓰는 카드예요", false), SAME));
        assertThat(read.price()).isEqualTo(new Price(18000, 18000));
        assertThat(read.selection()).isEqualTo(item(0, CARD.id()));
        assertThat(read.terms().combinations()).isEmpty();
        assertThatThrownBy(() -> read.choose(LISTING, item(0, null), "BUY", NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThat(read.choose(LISTING, item(0, CARD.id()), "BUY", NOW).intent()).isEqualTo("BUY");
    }


    @Test
    @DisplayName("금액을 하나도 읽지 못했거나 수량이나 옵션이 다른 금액, 예산을 넘는 금액은 다 읽지 못한 조건으로 승인하지도 주문서 준비를 맡기지도 못한다")
    void refusesPartWithoutUsablePrice() {
        var prepare = new Listing(1L, 2L, 3L, null, null, null, "PREPARE", 18900L, 2, LISTING.candidates(), null, List.of());
        for (var terms : List.of(part(null, 2, null, List.of(CARD)), part(0L, 2, null, List.of()), part(17000L, 1, null, List.of()), part(17000L, null, null, List.of()),
            part(17000L, 2, List.of("색 빨강"), List.of()), part(18901L, 2, null, List.of()))) {
            var read = reported(LISTING, terms);
            assertThat(read.selectable(LISTING)).as(terms.toString()).isFalse();
            assertThatThrownBy(() -> read.choose(LISTING, item(0, null), "BUY", NOW)).isInstanceOf(IllegalArgumentException.class);
            assertThat(reported(prepare, terms).selectable(prepare)).as("준비: " + terms).isFalse();
        }
    }


    @Test
    @DisplayName("주문서 준비만 맡긴 일은 합계를 다 읽지 못해도 읽은 금액으로 준비를 맡기지만, 구매 승인이나 카드와 포인트로는 바뀌지 않는다")
    void preparesWithPartlyReadPrice() {
        var prepare = new Listing(1L, 2L, 3L, null, null, null, "PREPARE", 18900L, 2, LISTING.candidates(), null, List.of());
        var read = reported(prepare, part(17000L, 2, null, List.of(CARD)));
        assertThat(read.selectable(prepare)).isTrue();
        assertThat(read.price()).isEqualTo(new Price(17000, 17000));
        assertThatThrownBy(() -> read.choose(prepare, item(0, null), "BUY", NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> read.choose(prepare, item(0, CARD.id()), "PREPARE", NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> read.choose(prepare, item(1000, null), "PREPARE", NOW)).isInstanceOf(IllegalArgumentException.class);

        var chosen = read.choose(prepare, item(0, null), "PREPARE", NOW);
        assertThat(chosen.intent()).isEqualTo("PREPARE");
        assertThatThrownBy(() -> chosen.compare(new Price(17000, 17000))).as("결제 제출의 금액 비교를 받지 않는다").isInstanceOf(IllegalArgumentException.class);
    }


    @Test
    @DisplayName("합계를 다 읽고 등록 카드만 읽지 못했으면 카드 없이 맡기고, 카드를 받지 않는 주문은 포인트로 모두 내야 맡긴다")
    void approvesWithoutReadCard() {
        for (boolean supported : List.of(true, false)) {
            var read = reported(LISTING, new Terms(2000L, 100L, "집", false, null, null, supported, List.of(), true, 17000L, 18900L, 2, List.of("색 파랑"), null, null, null, SAME));
            assertThat(read.selectable(LISTING)).isEqualTo(supported);
        }
    }


    private static final Card OTHER = new Card(UUID.randomUUID(), "다른카드", "5678");
    private static final Listing GIFT = new Listing(1L, 2L, 3L, null, null, null, "BUY", null, 1, List.of(
        new Candidate("gift", "선물", "가게", "https://example.com/gift", null, null, 20000L, 0L, null, null, null, null, true, List.of())), null, List.of());


    /** 상품 20,000원, 포인트 3,200원이 있는 주문서다. */
    private static Terms gift(LastChoice.Preferred preferred, Combination... rows) {
        return new Terms(0L, 0L, "집", true, 3200L, 3200L, true, List.of(CARD, OTHER), true, 20000L, 20000L, 1, List.of(), null, null, preferred, List.of(rows));
    }


    private static Selection paying(long points, UUID card) {
        return new Selection("gift", List.of(), 1, points, card);
    }


    private static LastChoice gifted(Terms terms) {
        var reading = LastChoice.open(NOW.plusSeconds(1800)).preview(GIFT, paying(0, null), NOW);
        return reading.report(GIFT, reading.lookupId(), terms, NOW);
    }


    @Test
    @DisplayName("카드 할인 2,000원과 포인트 3,200원이 겹치지 않으면 18,000원이나 16,800원만 맡길 수 있고 14,800원이 되는 조합은 거절한다")
    void neverAddsDiscountAndPoints() {
        var ready = gifted(gift(null, new Combination(CARD.id(), 0L, 2000L, 18000L, null), new Combination(CARD.id(), null, null, null, "함께 쓸 수 없어요"),
            new Combination(OTHER.id(), 3200L, 0L, 20000L, null)));
        assertThat(ready.choose(GIFT, paying(0, CARD.id()), "BUY", NOW).price()).isEqualTo(new Price(18000, 18000));
        assertThat(ready.choose(GIFT, paying(3200, OTHER.id()), "BUY", NOW).price()).isEqualTo(new Price(20000, 16800));
        for (var refused : List.of(paying(3200, CARD.id()), paying(0, OTHER.id()), paying(1000, OTHER.id()), paying(3200, null))) {
            assertThatThrownBy(() -> ready.choose(GIFT, refused, "BUY", NOW)).isInstanceOf(IllegalArgumentException.class);
        }
    }


    @Test
    @DisplayName("함께 쓸 수 없는 기본 포인트는 같은 카드로 되는 다른 금액이 있어도 0원으로 비우고 비운 금액을 남긴다")
    void remembersRefusedPoints() {
        var rows = new Combination[] {new Combination(CARD.id(), 0L, 2000L, 18000L, null), new Combination(CARD.id(), 3200L, null, null, "1,000원 단위로만 써요"),
            new Combination(CARD.id(), 3000L, 2000L, 18000L, null)};
        var refused = gifted(gift(new LastChoice.Preferred(CARD.id(), 3200L, "포인트를 모두 써요", false), rows));
        assertThat(refused.selection()).isEqualTo(paying(0, CARD.id()));
        assertThat(refused.terms().preferred().refusedPointsKrw()).isEqualTo(3200L);
        var usable = gifted(gift(new LastChoice.Preferred(CARD.id(), 3000L, "단위에 맞춰요", false), rows));
        assertThat(usable.selection()).isEqualTo(paying(3000, CARD.id()));
        assertThat(usable.terms().preferred().refusedPointsKrw()).isNull();
    }


    @Test
    @DisplayName("고른 포인트가 읽은 합계보다 크면 빠진 조합으로 보지 않되 맡기지는 못하고, 포인트를 쓴 합계를 읽지 않았으면 빠진 조합으로 본다")
    void readsPointsAboveTotal() {
        var preferred = new LastChoice.Preferred(CARD.id(), 19000L, null, false);
        var read = gifted(new Terms(0L, 0L, "집", true, 30000L, 30000L, true, List.of(CARD), true, 20000L, 20000L, 1, List.of(), null, null, preferred,
            List.of(new Combination(CARD.id(), null, 2000L, 18000L, null))));
        assertThat(read.quoted()).isTrue();
        assertThatThrownBy(() -> read.choose(GIFT, paying(19000, CARD.id()), "BUY", NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThat(read.choose(GIFT, paying(17000, CARD.id()), "BUY", NOW).price()).isEqualTo(new Price(18000, 1000));
        var unread = gifted(new Terms(0L, 0L, "집", true, 30000L, 30000L, true, List.of(CARD), true, 20000L, 20000L, 1, List.of(), null, null, preferred,
            List.of(new Combination(CARD.id(), 0L, 2000L, 18000L, null))));
        assertThat(unread.quoted()).isFalse();
    }


    @Test
    @DisplayName("포인트로 20,000원 전액을 내려는데 카드의 줄만 읽었으면 빠진 조합으로 보고, 카드 없는 줄을 읽으면 카드를 비워 맡길 수 있다")
    void wholePointsNeedCardlessRow() {
        var preferred = new LastChoice.Preferred(CARD.id(), 20000L, null, false);
        for (long discount : List.of(0L, 2000L)) {
            var onlyCard = gifted(new Terms(0L, 0L, "집", true, 30000L, 30000L, true, List.of(CARD), true, 20000L, 20000L, 1, List.of(), null, null, preferred,
                List.of(new Combination(CARD.id(), null, discount, 20000 - discount, null))));
            assertThat(onlyCard.quoted()).isFalse();
        }
        var whole = gifted(new Terms(0L, 0L, "집", true, 30000L, 30000L, true, List.of(CARD), true, 20000L, 20000L, 1, List.of(), null, null, preferred,
            List.of(new Combination(CARD.id(), null, 2000L, 18000L, null), new Combination(null, 20000L, 0L, 20000L, null))));
        assertThat(whole.quoted()).isTrue();
        assertThat(whole.selection()).isEqualTo(paying(20000, null));
        assertThat(whole.choose(GIFT, paying(20000, null), "BUY", NOW).price()).isEqualTo(new Price(20000, 0));
        var refused = gifted(new Terms(0L, 0L, "집", true, 30000L, 30000L, true, List.of(CARD), true, 20000L, 20000L, 1, List.of(), null, null, preferred,
            List.of(new Combination(CARD.id(), null, 2000L, 18000L, null), new Combination(null, 20000L, null, null, "전액은 쓸 수 없어요"))));
        assertThat(refused.quoted()).isTrue();
        assertThatThrownBy(() -> refused.choose(GIFT, paying(20000, null), "BUY", NOW)).isInstanceOf(IllegalArgumentException.class);
    }


    @Test
    @DisplayName("포인트를 쓰면 쿠폰이 빠져 카드의 합계가 20,000원으로 커지면 기준 합계 18,000원만큼의 포인트도 그 카드의 줄로 읽은 것이고 2,000원을 청구한다")
    void cardTotalAboveBaseCoversWholePoints() {
        var preferred = new LastChoice.Preferred(CARD.id(), 18000L, null, false);
        var read = gifted(new Terms(0L, 2000L, "집", true, 30000L, 30000L, true, List.of(CARD), true, 20000L, 18000L, 1, List.of(), null, null, preferred,
            List.of(new Combination(null, 0L, 2000L, 18000L, null), new Combination(CARD.id(), null, 0L, 20000L, null))));
        assertThat(read.quoted()).isTrue();
        assertThat(read.selection()).isEqualTo(paying(18000, CARD.id()));
        assertThat(read.choose(GIFT, paying(18000, CARD.id()), "BUY", NOW).price()).isEqualTo(new Price(20000, 2000));
    }


    @Test
    @DisplayName("카드를 고르지 않고 기준 합계 18,000원을 포인트로 모두 내려면 다른 카드의 줄이 있어도 카드 없는 줄을 읽어야 한다")
    void wholePointsWithoutCardNeedCardlessRow() {
        var preferred = new LastChoice.Preferred(null, 18000L, null, true);
        var byCard = new Combination(CARD.id(), null, 0L, 20000L, null);
        var onlyCard = gifted(new Terms(0L, 2000L, "집", true, 30000L, 30000L, true, List.of(CARD, OTHER), true, 20000L, 18000L, 1, List.of(), null, null, preferred, List.of(byCard)));
        assertThat(onlyCard.quoted()).isFalse();
        var cardless = gifted(new Terms(0L, 2000L, "집", true, 30000L, 30000L, true, List.of(CARD, OTHER), true, 20000L, 18000L, 1, List.of(), null, null, preferred,
            List.of(byCard, new Combination(null, 18000L, 2000L, 18000L, null))));
        assertThat(cardless.quoted()).isTrue();
        // 전액이 아니면 전처럼 어느 카드라도 하나를 읽으면 된다.
        var part = new LastChoice.Preferred(null, 17000L, null, true);
        assertThat(gifted(new Terms(0L, 2000L, "집", true, 30000L, 30000L, true, List.of(CARD, OTHER), true, 20000L, 18000L, 1, List.of(), null, null, part, List.of(byCard))).quoted()).isTrue();
    }


    @Test
    @DisplayName("18,000원 조합을 맡긴 뒤 주문서가 18,001원이면 기준 합계나 다른 조합이 아니라 맡긴 조합의 합계에서 오른 것으로 본다")
    void comparesWithChosenCombination() {
        var ready = gifted(gift(null, new Combination(CARD.id(), 0L, 2000L, 18000L, null), new Combination(OTHER.id(), 0L, 500L, 19500L, null),
            new Combination(OTHER.id(), 3200L, 0L, 20000L, null)));
        var chosen = ready.choose(GIFT, paying(0, CARD.id()), "BUY", NOW);
        assertThat(chosen.compare(new Price(18000, 18000))).isSameAs(chosen);

        var raised = chosen.compare(new Price(18001, 18001));
        assertThat(raised.change()).isEqualTo(new LastChoice.Change(new Price(18000, 18000), new Price(18001, 18001), true, false, false));
        assertThat(raised.price()).isEqualTo(new Price(18000, 18000));
        assertThat(raised.confirm(true, NOW).price()).isEqualTo(new Price(18001, 18001));
        assertThat(raised.confirm(false, NOW).change().declined()).isTrue();

        // 같은 18,001원이라도 합계가 20,000원인 조합을 맡겼으면 내린 금액이라 확인을 묻지 않는다.
        var other = ready.choose(GIFT, paying(3200, OTHER.id()), "BUY", NOW);
        assertThat(other.compare(new Price(18001, 14801)).change().pending()).isFalse();
    }


    @Test
    @DisplayName("고른 카드의 줄을 카드 없는 줄보다, 같은 포인트의 줄을 모든 포인트의 줄보다 먼저 쓴다")
    void prefersNearestCombination() {
        var terms = gift(null, new Combination(null, 0L, 0L, 20000L, null), new Combination(null, null, 100L, 19900L, null),
            new Combination(CARD.id(), null, 200L, 19800L, null), new Combination(CARD.id(), 3200L, 300L, 19700L, null));
        assertThat(terms.combinationOf(CARD.id(), 0).orElseThrow().orderTotalKrw()).isEqualTo(20000);
        assertThat(terms.combinationOf(CARD.id(), 100).orElseThrow().orderTotalKrw()).isEqualTo(19800);
        assertThat(terms.combinationOf(CARD.id(), 3200).orElseThrow().orderTotalKrw()).isEqualTo(19700);
        assertThat(terms.combinationOf(OTHER.id(), 3200).orElseThrow().orderTotalKrw()).isEqualTo(19900);
        assertThat(gift(null).combinationOf(CARD.id(), 0)).isEmpty();
    }


    @Test
    @DisplayName("합계가 맞지 않거나 목록에 없는 카드, 되풀이한 조합, 한도를 넘는 포인트의 줄은 받지 않는다")
    void refusesBrokenCombinations() {
        var good = new Combination(CARD.id(), 0L, 2000L, 18000L, null);
        for (var broken : List.of(new Combination(CARD.id(), 3200L, 2000L, 14800L, null), new Combination(UUID.randomUUID(), 0L, 0L, 20000L, null), good,
            new Combination(CARD.id(), 3201L, 0L, 20000L, null))) {
            assertThatThrownBy(() -> gift(null, good, broken)).isInstanceOf(LastChoice.CombinationMismatch.class);
        }
        assertThatThrownBy(() -> new Combination(null, 0L, 0L, 20000L, "함께 쓸 수 없어요")).isInstanceOf(LastChoice.CombinationMismatch.class);
        assertThatThrownBy(() -> new Combination(null, 0L, 0L, null, null)).isInstanceOf(LastChoice.CombinationMismatch.class);
    }


    @Test
    @DisplayName("사람이 합계를 물은 카드와 포인트는 비서의 기본값보다 먼저이고, 그 카드가 사라졌으면 다른 카드를 대신 고르지 않는다")
    void keepsAskedCard() {
        var ready = gifted(gift(null, new Combination(CARD.id(), 0L, 2000L, 18000L, null)));
        var reading = ready.preview(GIFT, paying(3200, OTHER.id()), NOW);
        assertThat(reading.asked()).isEqualTo(OTHER);
        var renamed = new Card(UUID.randomUUID(), "다른카드", "5678");
        var chosen = new LastChoice.Preferred(CARD.id(), 0L, "늘 쓰는 카드예요", false);
        var again = reading.report(GIFT, reading.lookupId(), new Terms(0L, 0L, "집", true, 3200L, 3200L, true, List.of(CARD, renamed), true, 20000L, 20000L, 1,
            List.of(), null, null, chosen, List.of(new Combination(renamed.id(), null, 0L, 20000L, null))), NOW);
        assertThat(again.selection()).isEqualTo(paying(3200, renamed.id()));
        assertThat(again.terms().preferred().reason()).isNull();
        assertThat(again.quoted()).isTrue();
        assertThat(again.asked()).isNull();
        var gone = reading.report(GIFT, reading.lookupId(), new Terms(0L, 0L, "집", true, 3200L, 3200L, true, List.of(CARD), true, 20000L, 20000L, 1,
            List.of(), null, null, chosen, List.of()), NOW);
        assertThat(gone.selection().cardId()).isNull();
        assertThat(gone.terms().preferred().leaveCardEmpty()).isTrue();
        assertThat(gone.quoted()).isFalse();
    }


    @Test
    @DisplayName("적립은 카드와 포인트 조합마다 첫 줄만 남기고 목록에 없는 카드, 한도를 넘는 포인트, 합계를 넘는 적립은 그 줄만 버린다")
    void keepsMatchingRewards() {
        var anyCard = new LastChoice.Reward(null, 0, 100L, null, null);
        var tooMuch = new LastChoice.Reward(CARD.id(), 5000, 18901L, null, null);
        var withPoints = new LastChoice.Reward(CARD.id(), 5000, 700L, 300L, "리뷰를 쓰면");
        var ready = reported(LISTING, with(List.of(anyCard, tooMuch, withPoints, new LastChoice.Reward(CARD.id(), 5000, 900L, null, null),
            new LastChoice.Reward(CARD.id(), 5001, 1L, null, null), new LastChoice.Reward(UUID.randomUUID(), 0, 1L, null, null)), null));
        assertThat(ready.terms().rewards()).containsExactly(anyCard, withPoints);
        assertThat(ready.selectable(LISTING)).isTrue();
    }


    @Test
    @DisplayName("비교는 같은 보고의 후보와 그 옵션만 가리킬 수 있고 후보 없는 비교는 연결하지 않은 채 받는다")
    void comparisonPointsToReportedCandidate() {
        assertThat(compared("cup", List.of("blue")).comparisons().getFirst().discountKrw()).isEqualTo(500L);
        assertThat(compared("cup", null).comparisons()).hasSize(1);
        // 비교만 하는 값이라 품절 옵션도 가리킬 수 있다.
        assertThat(compared("cup", List.of("red")).comparisons()).hasSize(1);
        assertThat(compared(null, null).comparisons()).hasSize(1);
        assertThatThrownBy(() -> compared("other", null)).isInstanceOf(LastChoice.ComparisonMismatch.class);
        assertThatThrownBy(() -> compared("cup", List.of("green"))).isInstanceOf(LastChoice.ComparisonMismatch.class);
        assertThatThrownBy(() -> compared("cup", List.of("blue", "red"))).isInstanceOf(LastChoice.ComparisonMismatch.class);
        assertThatThrownBy(() -> compared(null, List.of("blue"))).isInstanceOf(IllegalArgumentException.class);
    }


    private static Listing compared(String candidateId, List<String> optionIds) {
        return new Listing(1L, 2L, 3L, null, null, null, "BUY", null, 2, LISTING.candidates(), null, List.of(
            new LastChoice.Comparison("컵", "가게", "파랑", 2, "개", 18900L, 700L, null, null, null, candidateId, optionIds, 500L, 1000L)));
    }


    @Test
    @DisplayName("후보 값과 결제 예상액이 수량을 곱하지 않은 채 같으면 거절하고, 한 개 값에 수량을 곱한 예상액과 묶음 할인은 받는다")
    void refusesPriceAlreadyMultiplied() {
        // 이미 두 개 값인 후보 16,000원, 추가금과 배송비까지 더해도 수량을 곱하지 않은 금액이다.
        for (var wrong : List.of(priced(16000, 0, 2, 16000L, null), priced(16000, 500, 2, 18500L, null), priced(16000, 500, 2, 19000L, null),
            priced(16000, 0, 2, 15000L, 1000L), priced(8000, 0, 2, 8000L, null))) {
            assertThatThrownBy(wrong::requireUnitPrices).isInstanceOf(LastChoice.UnitPriceMismatch.class);
        }
        for (var right : List.of(priced(8000, 0, 2, 16000L, null), priced(8000, 500, 2, 19000L, null), priced(8000, 0, 2, 15000L, 1000L),
            // 하나를 사면 하나를 더 주어 할인을 뺀 금액이 한 개 값과 같다.
            priced(8000, 0, 2, 8000L, 8000L),
            // 수량이 하나면 곱할 것이 없고, 예상액을 읽지 못했으면 비교할 값이 없다.
            priced(8000, 0, 1, 8000L, null), priced(8000, 0, 2, null, null))) {
            assertThatCode(right::requireUnitPrices).doesNotThrowAnyException();
        }
    }


    @Test
    @DisplayName("한 개면 배송비가 붙지만 두 개를 사서 무료배송이 된 결제 예상액은 한 개 값과 배송비의 합과 같아도 받는다")
    void acceptsFreeShippingByQuantity() {
        assertThatCode(() -> compared(3000, 3000L, 6000L, List.of(), List.of()).requireUnitPrices()).doesNotThrowAnyException();
    }


    @Test
    @DisplayName("무료배송이 된 주문에서도 이미 두 개 값인 후보나 한 개 값만 적은 결제 예상액은 거절한다")
    void refusesUnmultipliedTotalWithFreeShipping() {
        var gift = List.of(new Variant("gift", "포장", "선물", null, 1000L, false));
        for (var wrong : List.of(compared(60000, 3000L, 60000L, List.of(), List.of()), compared(30000, 3000L, 30000L, List.of(), List.of()),
            compared(60000, 3000L, 62000L, gift, List.of("gift")))) {
            assertThatThrownBy(wrong::requireUnitPrices).isInstanceOf(LastChoice.UnitPriceMismatch.class);
        }
        assertThatCode(() -> compared(30000, 3000L, 60000L, List.of(), List.of()).requireUnitPrices()).doesNotThrowAnyException();
    }


    @Test
    @DisplayName("값이 하나뿐인 옵션 묶음은 비교에 적지 않아도 추가 금액을 더해 수량을 곱했는지 확인한다")
    void fillsSingleOptionBeforeCheckingQuantity() {
        var seat = List.of(new Variant("seat", "좌석", "가운데", null, 1000L, false));
        for (var missing : Arrays.<List<String>>asList(null, List.of())) {
            assertThatThrownBy(() -> compared(60000, null, 61000L, seat, missing).requireUnitPrices()).isInstanceOf(LastChoice.UnitPriceMismatch.class);
            assertThatCode(() -> compared(30000, null, 62000L, seat, missing).requireUnitPrices()).doesNotThrowAnyException();
        }
    }


    /** 두 개를 요청한 후보 하나와, 그 후보를 가리키는 비교다. */
    private static Listing compared(long price, Long shipping, Long expected, List<Variant> options, List<String> optionIds) {
        var candidate = new Candidate("cup", "컵", "가게", "https://example.com/product", null, null, price, shipping, null, null, null, null, true, options);
        return new Listing(1L, 2L, 3L, null, null, null, "BUY", null, 2, List.of(candidate), null, List.of(
            new LastChoice.Comparison("컵", "가게", null, null, null, expected, null, null, null, null, "cup", optionIds, null, null)));
    }


    /** 추가금이 있으면 배송비 2,000원도 붙는 후보 하나와 그 비교다. */
    private static Listing priced(long price, long extra, int quantity, Long expected, Long discount) {
        var candidate = new Candidate("cup", "컵", "가게", "https://example.com/product", null, null, price, extra == 0 ? null : 2000L, null, null, null, null, true,
            List.of(new Variant("blue", "색", "파랑", null, extra, false)));
        return new Listing(1L, 2L, 3L, null, null, null, "BUY", null, quantity, List.of(candidate), null, List.of(
            new LastChoice.Comparison("컵", "가게", "파랑", null, null, expected, null, null, null, null, "cup", List.of("blue"), discount, null)));
    }


    @Test
    @DisplayName("새 칸이 생기기 전에 저장한 후보와 조건 JSON을 빈 값으로 읽고, 합계를 읽은 조합이 없으면 다시 읽기만 받는다")
    void readsCardSavedBeforeBenefits() {
        var json = JsonMapper.builder().build();
        var listing = json.readValue("""
            {"questionId":1,"workId":2,"subtaskId":3,"scope":"BUY","quantity":2,"candidates":[{"id":"cup","title":"컵","store":"가게",
            "url":"https://example.com/product","priceKrw":8000,"available":true,"options":[{"id":"blue","group":"색","label":"파랑","extraKrw":500,"soldOut":false}]}],
            "comparisons":[{"title":"컵","expectedTotalKrw":18900}]}
            """, Listing.class);
        var choice = json.readValue("""
            {"revision":3,"expiresAt":"2026-12-14T00:30:00Z","optionsOpened":false,"selection":{"candidateId":"cup","optionIds":["blue"],"quantity":2,"pointsKrw":0},
            "terms":{"shippingKrw":2000,"discountKrw":100,"destination":"집","pointsSupported":true,"balanceKrw":20000,"usableKrw":5000,"cardsSupported":true,
            "cards":[{"id":"%s","issuer":"가족카드","lastFour":"1234"}],"ready":true,"orderSubtotalKrw":17000,"orderTotalKrw":18900,"quantity":2,"options":["색 파랑"]},
            "price":{"orderTotalKrw":18900,"chargeKrw":18900},"reopening":false}
            """.formatted(CARD.id()), LastChoice.class);
        assertThat(listing.comparisons().getFirst().candidateId()).isNull();
        assertThat(listing.candidates().getFirst().noShipping()).as("알리지 않았으면 배송이 있는 상품이다").isNull();
        assertThat(listing.candidates().getFirst().difference()).isNull();
        assertThat(listing.quantityUnit()).isNull();
        assertThat(choice.consents()).isEmpty();
        assertThat(choice.terms().rewards()).isEmpty();
        assertThat(choice.terms().preferred()).isNull();
        assertThat(choice.selectable(listing)).isFalse();
        assertThatThrownBy(() -> choice.choose(listing, item(0, CARD.id()), "BUY", NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThat(choice.preview(listing, item(0, CARD.id()), NOW).asked()).isEqualTo(CARD);
    }


    @Test
    @DisplayName("우선 카드와 다르다는 표시는 비서가 고른 카드가 남을 때만 남고, 비웠거나 목록에 없거나 사람이 고른 카드로 바뀌면 버린다")
    void keepsCardChangedOnlyWithItsCard() {
        var changed = new LastChoice.Preferred(CARD.id(), 0L, "우선 카드가 없어 바꿨어요", false, null, true);
        var ready = reported(LISTING, with(null, changed));
        assertThat(ready.terms().preferred().cardChanged()).isTrue();
        assertThat(reported(LISTING, with(null, new LastChoice.Preferred(CARD.id(), 5001L, null, false, null, true))).terms().preferred().cardChanged())
            .as("한도를 넘는 포인트만 버리면 카드는 그대로다").isTrue();
        assertThat(reported(LISTING, with(null, new LastChoice.Preferred(UUID.randomUUID(), 0L, null, false, null, true))).terms().preferred().cardChanged()).isNull();
        assertThat(new LastChoice.Preferred(CARD.id(), 0L, null, true, null, true).cardChanged()).isNull();
        assertThat(new LastChoice.Preferred(CARD.id(), 0L, null, false, null, false).cardChanged()).isNull();

        var asked = ready.preview(LISTING, item(1000, CARD.id()), NOW);
        assertThat(asked.report(LISTING, asked.lookupId(), with(null, changed), NOW).terms().preferred().cardChanged())
            .as("포인트만 바꿔 다시 읽으면 카드는 그대로다").isTrue();
        var other = new Terms(2000L, 100L, "집", true, 20000L, 5000L, true, List.of(CARD, OTHER), true, 17000L, 18900L, 2, List.of("색 파랑"), null, null,
            new LastChoice.Preferred(OTHER.id(), 0L, null, false, null, true), SAME);
        assertThat(asked.report(LISTING, asked.lookupId(), other, NOW).terms().preferred())
            .extracting(LastChoice.Preferred::cardId, LastChoice.Preferred::cardChanged)
            .as("사람이 고른 카드가 비서의 기본값과 다르다").containsExactly(CARD.id(), null);
    }


    @Test
    @DisplayName("동의 기록은 정한 순서로만 바뀌고 앞 조회에서 남은 시도는 누르지 않은 것으로 되돌리지 못한다")
    void consentOrder() {
        var lookup = UUID.randomUUID();
        var trying = new ChoiceConsent(UUID.randomUUID(), "가게", "소식 쿠폰", ConsentState.TRYING, lookup);
        assertThat(trying.moved(ConsentState.ALREADY, lookup).state()).isEqualTo(ConsentState.ALREADY);
        assertThat(trying.moved(ConsentState.ALREADY, UUID.randomUUID())).isSameAs(trying);
        assertThat(trying.moved(ConsentState.ALREADY, null)).isSameAs(trying);
        var missed = trying.moved(ConsentState.NOT_RECEIVED, null);
        assertThat(missed.state()).isEqualTo(ConsentState.NOT_RECEIVED);
        assertThat(missed.moved(ConsentState.ALREADY, lookup)).isSameAs(missed);
        var received = missed.moved(ConsentState.RECEIVED, null);
        assertThat(received.state()).isEqualTo(ConsentState.RECEIVED);
        for (var next : ConsentState.values()) {
            assertThat(received.moved(next, lookup)).isSameAs(received);
        }
    }
}
