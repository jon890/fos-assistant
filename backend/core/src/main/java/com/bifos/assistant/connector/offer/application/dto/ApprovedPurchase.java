package com.bifos.assistant.connector.offer.application.dto;

import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.Order;

/**
 * 사람이 구매를 맡겼고 아직 보내지 않은 카드다.
 *
 * @param order 사람이 승인한 주문. 금액은 내역에서 찾을 금액이라 승인한 금액보다 내렸을 수 있다
 */
public record ApprovedPurchase(ProductOffer row, LastChoice choice, Order order) {
}
