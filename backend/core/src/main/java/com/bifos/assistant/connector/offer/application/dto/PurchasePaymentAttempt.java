package com.bifos.assistant.connector.offer.application.dto;

import com.bifos.assistant.connector.financial.application.dto.PurchasePaymentEvidence;
import java.util.UUID;

/** 최종 사용자 승인을 커밋한 뒤 한 번만 실행할 요청이다. */
public record PurchasePaymentAttempt(UUID offerId, UUID actionId, PurchasePaymentEvidence evidence) {
}
