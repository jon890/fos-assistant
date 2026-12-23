package com.bifos.assistant.connector.offer.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.connector.offer.domain.LastChoice.Candidate;
import com.bifos.assistant.connector.offer.domain.LastChoice.Card;
import com.bifos.assistant.connector.offer.domain.LastChoice.Listing;
import com.bifos.assistant.connector.offer.domain.LastChoice.Price;
import com.bifos.assistant.connector.offer.domain.LastChoice.Selection;
import com.bifos.assistant.connector.offer.domain.LastChoice.Terms;
import com.bifos.assistant.connector.offer.domain.LastChoice.Variant;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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
            ready.price(), null, null, null, null, false);
        assertThat(oldReady.selectable(LISTING)).isFalse();
        assertThat(oldReady.preview(LISTING, item(0, null), NOW).lookupId()).isNotNull();
    }


    @Test
    @DisplayName("비교 후보의 확인 적립이 결제 예상액보다 크면 잘못된 체감가를 카드에 올리지 않는다")
    void rejectsRewardBeyondTotal() {
        assertThatThrownBy(() -> new LastChoice.Comparison("컵", "가게", "한 개", 1, "개", 1000L, 1001L, null, null, null))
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
}
