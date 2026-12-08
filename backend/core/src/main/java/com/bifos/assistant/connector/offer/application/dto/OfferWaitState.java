package com.bifos.assistant.connector.offer.application.dto;

import java.util.List;

/**
 * 한 하위 작업의 상품 고르기 카드와 구매 승인 카드의 기다림이다(docs/features/connectors/purchase-flow/design.md 의 「PR6 카드 한 장(서버)」).
 *
 * @param human 사람이 고르거나 승인할 카드가 있다
 * @param timedOut 수명이 지난 카드가 있다
 * @param inputs 기준 실행 뒤에 사람이 고른 카드의 다시 실행 입력
 */
public record OfferWaitState(boolean human, boolean timedOut, List<String> inputs) {

    public OfferWaitState {
        inputs = List.copyOf(inputs);
    }
}
