package com.bifos.assistant.connector.offer.application.dto;

import java.time.Instant;
import java.util.UUID;

/** 다른 구매의 제출이 끝나기를 기다리는 승인 하나다. {@code waitId} 로 같은 카드에서 다시 누른 승인과 구별한다. */
public record PurchaseApprovalWait(UUID waitId, Long userId, UUID offerId, PurchaseApprovalDecision decision, Instant until) {
}
