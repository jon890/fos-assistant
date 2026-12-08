package com.bifos.assistant.connector.offer.application.dto;

import java.util.UUID;

/**
 * 막힌 주문서 준비 넘기기를 기억한 카드다(docs/features/connectors/purchase-flow/design.md 의 「막힌 넘기기의 다시 하기」).
 *
 * @param offerId 그 카드의 공개 번호
 * @param live 준비 권한(30분)이 아직 남았다. 끝났으면 같은 카드로 다시 할 수 없고 다시 찾기로 새로 시작한다
 * @param cardAgent 카드를 띄운 에이전트가 하위 작업의 에이전트와 다르면(손자 실행이 띄운 카드) 그 code. 같거나 찾지 못하면 null
 */
public record PreparationHandoff(UUID offerId, boolean live, String cardAgent) {
}
