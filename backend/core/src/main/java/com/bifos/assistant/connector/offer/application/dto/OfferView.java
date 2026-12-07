package com.bifos.assistant.connector.offer.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * 화면이 그리는 상품 고르기 카드 한 장이다. 서비스 이름을 담지 않는다. 카드는 플러그인이 낸 원문만으로 그린다.
 *
 * @param status {@code OPEN}, {@code CHOSEN}, {@code CANCELLED}, {@code EXPIRED}. 수명이 지난 열린 카드는 {@code EXPIRED} 다
 * @param expiresAt 판매처 단추를 끄는 서버 시각
 * @param rootExecutionId 카드를 띄운 실행 트리의 루트. 화면이 그 답 아래에 카드를 그린다. 찾지 못하면 null
 * @param snapshot 카드 원문
 * @param choice 고른 값. 고르지 않았으면 null
 * @param actionId 고른 뒤 열린 승인 요청 번호. 없으면 null
 */
public record OfferView(UUID offerId, String status, Instant expiresAt, Long rootExecutionId, JsonNode snapshot, JsonNode choice,
    UUID actionId, @JsonInclude(JsonInclude.Include.NON_NULL) PurchaseApprovalView purchaseApproval) {

    public OfferView(UUID offerId, String status, Instant expiresAt, Long rootExecutionId, JsonNode snapshot, JsonNode choice, UUID actionId) {
        this(offerId, status, expiresAt, rootExecutionId, snapshot, choice, actionId, null);
    }
}
