package com.bifos.assistant.connector.approval.application.dto;

import java.util.UUID;

/**
 * 상품 고르기 카드의 판매처 단추가 연 승인 줄이다.
 *
 * @param actionId 승인 줄의 번호. 카드 줄의 {@code action_id} 에 적는다
 * @param publicId 화면과 모델에 보이는 승인 요청 번호
 */
public record OfferCheckout(Long actionId, UUID publicId) {
}
