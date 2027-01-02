package com.bifos.assistant.connector.offer.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.connector.offer.domain.LastChoice.Candidate;
import com.bifos.assistant.connector.offer.domain.LastChoice.Listing;
import com.bifos.assistant.connector.offer.domain.LastChoice.OrderCheck;
import com.bifos.assistant.connector.offer.domain.LastChoice.Price;
import com.bifos.assistant.connector.offer.domain.LastChoice.Selection;
import com.bifos.assistant.connector.offer.domain.LastChoice.Terms;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.domain.type.OfferStatus;
import com.bifos.assistant.shared.contract.common.ChoiceStage;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ChoiceCardsTest {
    private static final Instant NOW = Instant.parse("2026-12-31T00:00:00Z");
    private static final Instant DEADLINE = NOW.plusSeconds(600);
    private static final Price PRICE = new Price(8000, 8000);
    private static final OrderCheck ABSENT = OrderCheck.of(UUID.randomUUID(), NOW, true, PRICE);

    private final ProductOffer offer = mock(ProductOffer.class);
    private final ChoiceCards cards = spy(new ChoiceCards(null, null));


    private LastChoice approved() {
        when(offer.bindingId()).thenReturn(null);
        when(offer.publicId()).thenReturn(UUID.randomUUID());
        when(offer.status()).thenReturn(OfferStatus.CHOSEN);
        var candidate = new Candidate("cup", "컵", "가게", "https://example.com/cup", null, null, 8000L, null, null, null, null, null, true, List.of());
        var listing = new Listing(1L, 2L, 3L, null, null, null, "BUY", 8000L, 1, List.of(candidate), null, List.of());
        doReturn(listing).when(cards).listing(offer);
        var terms = new Terms(0L, 0L, "집", false, null, null, false, List.of(), true, 8000L, 8000L, 1, List.of(), null);
        return new LastChoice(2, DEADLINE, false, new Selection("cup", List.of(), 1, 0, null), null, terms, PRICE, "BUY",
            null, NOW, null, false, List.of(), null, true, NOW, null, NOW, null, false);
    }


    @Test
    @DisplayName("미결제를 확인하고 같은 승인으로 다시 준비할 때는 화면부터 읽고 조건을 대조하며 막히면 이유를 보고한다")
    void readsScreenBeforePreparingAgain() {
        var choice = approved();
        when(offer.actionId()).thenReturn(4L);
        var reopened = choice.reopen(NOW, DEADLINE, ABSENT);
        assertThat(cards.resume(offer, reopened)).startsWith("주문 내역과 결제 내역").contains("현재 화면을 먼저 읽고", "같은 주문서", "막힌 이유", "제출하지 않고 사람에게 다시 묻는다", "한 번만 누른다");
        assertThat(ChoiceCards.stage(offer, reopened, DEADLINE)).isEqualTo(ChoiceStage.EXPIRED);
    }


    @Test
    @DisplayName("첫 구매이거나 승인 연결 또는 미결제 확인이 없으면 주문서 재준비 안내를 넣지 않는다")
    void keepsOriginalInstructionsWithoutConfirmedRetry() {
        var choice = approved();
        when(offer.actionId()).thenReturn(null);
        assertThat(cards.resume(offer, choice)).startsWith("사람이 마지막 선택을 마쳤다");
        var reopened = choice.reopen(NOW, DEADLINE, ABSENT);
        assertThat(cards.resume(offer, reopened)).doesNotContain("현재 화면을 먼저 읽고");
        when(offer.actionId()).thenReturn(4L);
        assertThat(cards.resume(offer, reopened.withOrderCheck(null))).doesNotContain("현재 화면을 먼저 읽고");
        assertThat(cards.resume(offer, reopened.withOrderCheck(ABSENT.doubtful(false)))).doesNotContain("현재 화면을 먼저 읽고");
    }
}
