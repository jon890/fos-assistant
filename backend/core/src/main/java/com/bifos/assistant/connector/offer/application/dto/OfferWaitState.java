package com.bifos.assistant.connector.offer.application.dto;

import java.time.Instant;
import java.util.List;

/**
 * 한 하위 작업의 상품 고르기 카드와 구매 승인 카드의 기다림이다(docs/features/connectors/purchase-flow/design.md 의 「PR6 카드 한 장(서버)」).
 *
 * @param human 사람이 고르거나 승인할 카드가 있다
 * @param timedOut 수명이 지난 카드가 있다
 * @param inputs 기준 실행 뒤에 사람이 고른 카드의 다시 실행 입력
 * @param picked 그 입력 가운데 사람이 카드에서 누른 것이 있다. 제출하지 못해 서버가 다시 준비시킨 것은 세지 않는다
 * @param purchaseChosenAt 결제까지 맡긴 채 아직 끝나지 않은 마지막 선택을 누른 시각. 넘길 입력이 없어도 준다. 여럿이면 가장 이른 것이고 없으면 null 이다
 */
public record OfferWaitState(boolean human, boolean timedOut, List<String> inputs, boolean picked, Instant purchaseChosenAt) {

    public OfferWaitState {
        inputs = List.copyOf(inputs);
    }
}
