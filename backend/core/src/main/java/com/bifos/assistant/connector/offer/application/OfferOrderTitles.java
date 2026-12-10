package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.connector.approval.application.port.PurchaseOrderTitles;
import com.bifos.assistant.connector.offer.application.dto.CheckoutDraft;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.crypto.domain.TextCipher;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 카드에 봉인한 주문서에서 상품 이름만 꺼낸다. 다른 칸은 내보내지 않는다. */
@Component
@RequiredArgsConstructor
class OfferOrderTitles implements PurchaseOrderTitles {

    private final ProductOfferRepository offers;
    private final TextCipher cipher;


    @Override
    public Optional<String> title(Long userId, Long productOfferId) {
        if (productOfferId == null) {
            return Optional.empty();
        }
        try {
            return offers.findById(productOfferId)
                .filter(offer -> Objects.equals(offer.userId(), userId))
                .flatMap(offer -> CheckoutDrafts.open(cipher, offer))
                .map(CheckoutDraft::sheet)
                .map(CheckoutDraft.Sheet::title)
                .filter(title -> !title.isBlank());
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }
}
