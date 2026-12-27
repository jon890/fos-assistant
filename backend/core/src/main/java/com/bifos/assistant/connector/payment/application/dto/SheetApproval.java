package com.bifos.assistant.connector.payment.application.dto;

import java.util.UUID;

/**
 * 넘기는 주문서와 이어진 승인이다.
 *
 * @param offerId 이어진 승인 카드. 없으면 null
 * @param differentOrder 비서가 다른 주문이라고 밝혔는가. 밝혔으면 어떤 카드와도 잇지 않는다
 */
public record SheetApproval(UUID offerId, boolean differentOrder) {

    public SheetApproval {
        offerId = differentOrder ? null : offerId;
    }


    /** 이번에 이어진 카드가 없으면 처음 넘길 때의 카드다. */
    public UUID or(UUID earlier) {
        return offerId != null || differentOrder ? offerId : earlier;
    }
}
