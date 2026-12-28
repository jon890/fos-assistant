package com.bifos.assistant.connector.offer.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.connector.action.application.ConnectorApprovalBrowser;
import com.bifos.assistant.connector.financial.application.PurchaseOrigins;
import com.bifos.assistant.connector.offer.application.dto.CheckoutDraft;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CheckoutPreparationGrantsTest {

    @Test
    @DisplayName("주문 준비와 탭 이름이 같아도 다른 자리에 조작 허락을 주지 않는다")
    void ignoresTheDraftOfAnotherSeat() {
        var now = Instant.parse("2026-12-28T00:00:00Z");
        var differentWork = new BrowserKey(7L, "turn:2");
        var offers = mock(ProductOfferRepository.class);
        var offer = mock(ProductOffer.class);
        var drafts = mock(CheckoutDrafts.class);
        var draft = mock(CheckoutDraft.class);
        var browsers = mock(ConnectorApprovalBrowser.class);
        var origins = mock(PurchaseOrigins.class);
        var grants = new CheckoutPreparationGrants(offers, drafts, Clock.fixed(now, ZoneOffset.UTC), origins, browsers, mock(LastChoiceOffers.class));
        when(offers.findByUserIdAndSealedCheckoutDraftIsNotNullOrderByIdDesc(7L)).thenReturn(List.of(offer));
        when(drafts.read(offer)).thenReturn(Optional.of(draft));
        when(draft.executionId()).thenReturn(11L);
        when(draft.productTab()).thenReturn("T1");
        when(draft.expiry()).thenReturn(now.plusSeconds(30));

        assertThat(grants.find(differentWork, 1L, 11L, "T1", "https://example.com/product")).isEmpty();

        verify(browsers).sameSeat(differentWork, 11L);
        verifyNoInteractions(origins);
    }
}
