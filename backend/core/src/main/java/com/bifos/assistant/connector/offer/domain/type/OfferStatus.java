package com.bifos.assistant.connector.offer.domain.type;

/**
 * 상품 고르기 카드의 상태다(docs/features/connectors/purchase-flow/design.md 의 「PR3 상품 고르기 카드」). DB 에 이름 그대로 저장되므로 값을
 * 바꾸면 마이그레이션이 필요하다.
 */
public enum OfferStatus {
    /** 판매처 단추를 누를 수 있다. 수명이 지나면 화면에는 {@link #EXPIRED} 로 보인다 */
    OPEN,
    /** 판매처를 한 번 골랐다. 다시 고를 수 없다 */
    CHOSEN,
    /** 사용자가 취소했거나, 하위 작업을 그만두거나 다시 해 끝냈다. 주문을 시작하지 않는다 */
    CANCELLED,
    /** 수명이 지난 뒤 고르기가 와 끝냈다 */
    EXPIRED,
    /** 같은 대화에 새 카드가 생겨 판매처 단추를 끈 상태다. 고르거나 취소한 카드는 여기로 바꾸지 않는다 */
    FOLDED,
    /**
     * 하위 작업이 띄운 카드의 시간이 지나 사용자가 다시 찾기를 눌렀다. 누른 시각은 {@code choice.retried_at} 이다. 그 하위 작업이 같은 상품을 다시 읽어 새 카드를
     * 띄운다(docs/features/connectors/purchase-flow/design.md 의 「다시 찾기」). 누른 시각이 없으면 결제 묶음이 다시 고르게 했거나, 시간이 지난 로그인 카드를 다시 열면서 끝낸 카드다
     */
    RETRIED
}
