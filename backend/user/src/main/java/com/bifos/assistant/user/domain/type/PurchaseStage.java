package com.bifos.assistant.user.domain.type;

/**
 * 맡은 구매가 한 사이트에서 이른 단계다(docs/features/connectors/purchase-site-reach/spec.md 의 「단계」). 적은 순서가 곧 앞뒤이고 뒤일수록 멀리
 * 간 것이다. 이름이 {@code user_purchase_reach.stage} 에 그대로 남으므로 바꾸지 않는다.
 */
public enum PurchaseStage {
    LOGIN,
    ITEM,
    ORDER_SHEET,
    PAY_CARD,
    PAID
}
