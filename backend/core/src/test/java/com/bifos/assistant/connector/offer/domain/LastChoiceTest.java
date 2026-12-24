package com.bifos.assistant.connector.offer.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.connector.offer.domain.LastChoice.Candidate;
import com.bifos.assistant.connector.offer.domain.LastChoice.Card;
import com.bifos.assistant.connector.offer.domain.LastChoice.Listing;
import com.bifos.assistant.connector.offer.domain.LastChoice.Price;
import com.bifos.assistant.connector.offer.domain.LastChoice.Selection;
import com.bifos.assistant.connector.offer.domain.LastChoice.Terms;
import com.bifos.assistant.connector.offer.domain.LastChoice.Variant;
import com.bifos.assistant.connector.offer.domain.type.ConsentState;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class LastChoiceTest {
    private static final Instant NOW = Instant.parse("2026-12-14T00:00:00Z");
    private static final Card CARD = new Card(UUID.randomUUID(), "가족카드", "1234");
    private static final Listing LISTING = new Listing(1L, 2L, 3L, null, null, null, "BUY", 18900L, 2, List.of(
        new Candidate("cup", "컵", "가게", "https://example.com/product", null, null, 8000L, null, null, null, null, true, List.of(
            new Variant("blue", "색", "파랑", null, 500L, false), new Variant("red", "색", "빨강", null, 0L, true)))),
        null, List.of());
    private static final Terms TERMS = new Terms(2000L, 100L, "집", true, 20000L, 18900L, true, List.of(CARD), true, 17000L, 18900L, 2, List.of("색 파랑"), null);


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


    @Test
    @DisplayName("간편결제는 이름만으로 고르고, 배송지가 없고 결제 수단을 아직 모르는 예매도 결제 화면에서 고르기로 승인할 수 있다")
    void simplePayAndLaterMethod() {
        var toss = new Card(UUID.randomUUID(), "토스페이", null);
        var later = Card.later();
        assertThat(toss.label()).isEqualTo("토스페이");
        assertThat(toss.undecided()).isFalse();
        assertThat(later.undecided()).isTrue();
        for (String wrong : List.of("", "12", "12345", "12a4")) {
            assertThatThrownBy(() -> new Card(UUID.randomUUID(), "토스페이", wrong)).isInstanceOf(LastChoice.CardNameMismatch.class);
        }
        var seat = new Candidate("show", "영화", "극장", "https://example.com/show", null, null, 7000L, null, null, null, null, true, List.of());
        var listing = new Listing(1L, 2L, 3L, null, null, null, "BUY", null, 2, List.of(seat), null, List.of());
        var selection = new Selection("show", List.of(), 2, 0, null);
        var waiting = LastChoice.open(NOW.plusSeconds(1800)).preview(listing, selection, NOW);
        var terms = new Terms(0L, 0L, null, false, null, null, true, List.of(toss, later), true, 14000L, 14000L, 2, List.of(), null);
        var ready = waiting.report(listing, waiting.lookupId(), terms, NOW);
        assertThat(ready.selectable(listing)).isTrue();
        for (var card : List.of(toss, later)) {
            assertThat(ready.choose(listing, new Selection("show", List.of(), 2, 0, card.id()), "BUY", NOW).price()).isEqualTo(new Price(14000, 14000));
        }
        assertThatThrownBy(() -> ready.choose(listing, selection, "BUY", NOW)).as("고르지 않고 승인할 수 없다").isInstanceOf(IllegalArgumentException.class);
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
        var uncertain = new Candidate("water", "탄산수", "가게", "https://example.com/water", null, null, 12900, 0L, null, null, null, true, List.of(unknown));
        var verified = new Candidate("water", "탄산수", "가게", "https://example.com/water", null, null, 12900, 0L, null, null, null, true, List.of(known));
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
        var plain = new Candidate("plain", "무지 컵", "가게", "https://example.com/plain", null, null, 8000, null, null, null, null, true, List.of());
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
        var over = read.report(LISTING, read.lookupId(), new Terms(2000L, 0L, "집", true, 20000L, 19000L, true, List.of(CARD), true, 17000L, 19000L, 2, List.of("색 파랑"), null), NOW);
        assertThat(over.selectable(LISTING)).isFalse();
    }


    @Test
    @DisplayName("할인된 후보가와 주문서의 할인 전 금액이 다르면 실제 주문 합계를 표시하고 이중 차감하지 않는다")
    void usesActualOrderTotal() {
        var listing = new Listing(1L, 2L, 3L, null, null, null, "BUY", null, 1, List.of(
            new Candidate("water", "탄산수", "가게", "https://example.com/water", null, null, 9400L, 0L, null, null, null, true, List.of())), null, List.of());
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
            ready.price(), null, null, null, null, false, null);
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
    @DisplayName("인증 없는 인상은 그때 본 금액만 수락하며 추가 인상은 다시 확인한다")
    void increase() {
        var chosen = ready().choose(LISTING, item(2000, CARD.id()), "BUY", NOW);
        var raised = chosen.compare(new Price(19400, 17400), false);
        assertThat(raised.change().pending()).isTrue();
        assertThat(raised.confirm(false, NOW).change().declined()).isTrue();
        var accepted = raised.confirm(true, NOW);
        assertThat(accepted.price()).isEqualTo(new Price(19400, 17400));
        assertThatThrownBy(() -> accepted.confirm(true, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThat(accepted.compare(new Price(19500, 17500), false).change().pending()).isTrue();
        assertThat(chosen.compare(new Price(19400, 17400), true).change().pending()).isFalse();
        var lower = chosen.compare(new Price(18400, 16400), false);
        assertThat(lower.change()).isEqualTo(new LastChoice.Change(chosen.price(), new Price(18400, 16400), false, false));
    }


    @Test
    @DisplayName("선택 기한 막바지에 맡겨도 맡긴 때부터 30분 동안 금액 확인과 제출을 받고, 기한이 넉넉하면 앞당기지 않는다")
    void chooseLeavesCheckoutWindow() {
        // 기한 30분 가운데 29분에 맡긴다. 이전에는 1분 뒤 금액 확인과 제출이 기한 지남으로 거절됐다.
        var late = NOW.plusSeconds(29 * 60);
        var chosen = ready().choose(LISTING, item(2000, CARD.id()), "BUY", late);
        assertThat(chosen.expiresAt()).isEqualTo(late.plus(LastChoice.CHECKOUT_WINDOW));
        var raised = chosen.compare(new Price(19400, 17400), false);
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
        return new Terms(2000L, 100L, "집", true, 20000L, 5000L, true, List.of(CARD), true, 17000L, 18900L, 2, List.of("색 파랑"), null, rewards, preferred);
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
        assertThat(ready.price()).isEqualTo(new Price(18900, 13900));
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
            new LastChoice.Preferred(CARD.id(), 18900L, "늘 쓰는 카드예요", false));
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
            List.of(new LastChoice.Reward(null, 0, 100L, null, null)), new LastChoice.Preferred(CARD.id(), 5000L, "늘 쓰는 카드예요", false));
        var unread = reported(LISTING, terms);
        assertThat(unread.selection()).isEqualTo(item(0, null));
        assertThat(unread.terms().rewards()).isEmpty();
        assertThat(unread.terms().preferred()).isNull();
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
        var candidate = new Candidate("cup", "컵", "가게", "https://example.com/product", null, null, price, shipping, null, null, null, true, options);
        return new Listing(1L, 2L, 3L, null, null, null, "BUY", null, 2, List.of(candidate), null, List.of(
            new LastChoice.Comparison("컵", "가게", null, null, null, expected, null, null, null, null, "cup", optionIds, null, null)));
    }


    /** 추가금이 있으면 배송비 2,000원도 붙는 후보 하나와 그 비교다. */
    private static Listing priced(long price, long extra, int quantity, Long expected, Long discount) {
        var candidate = new Candidate("cup", "컵", "가게", "https://example.com/product", null, null, price, extra == 0 ? null : 2000L, null, null, null, true,
            List.of(new Variant("blue", "색", "파랑", null, extra, false)));
        return new Listing(1L, 2L, 3L, null, null, null, "BUY", null, quantity, List.of(candidate), null, List.of(
            new LastChoice.Comparison("컵", "가게", "파랑", null, null, expected, null, null, null, null, "cup", List.of("blue"), discount, null)));
    }


    @Test
    @DisplayName("새 칸이 생기기 전에 저장한 후보와 조건 JSON을 빈 값으로 읽고 그대로 고를 수 있다")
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
        assertThat(choice.consents()).isEmpty();
        assertThat(choice.terms().rewards()).isEmpty();
        assertThat(choice.terms().preferred()).isNull();
        assertThat(choice.choose(listing, item(0, CARD.id()), "BUY", NOW).intent()).isEqualTo("BUY");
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
