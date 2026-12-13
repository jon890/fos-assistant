package com.bifos.assistant.connector.payment.domain;

import com.bifos.assistant.connector.action.domain.ConnectorAction;

/**
 * 잠근 결제 묶음 첫 줄과 그 상태다. 전이는 이 첫 줄을 잠근 뒤 상태를 조건으로 한다(docs/features/connectors/payment-handoff/design.md 의 「상태 전이」).
 *
 * @param first 묶음 첫 줄
 * @param flow 첫 줄에 봉인한 묶음 상태
 */
public record PaymentRoot(ConnectorAction first, PaymentFlow flow) {
}
