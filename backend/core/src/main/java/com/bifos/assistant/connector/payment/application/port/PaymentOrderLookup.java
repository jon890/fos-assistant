package com.bifos.assistant.connector.payment.application.port;

import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;
import java.util.Set;

/**
 * 그 사이트의 주문 후보를 읽어 오게 하는 경계다(docs/features/connectors/payment-handoff/design.md 의 「두 경계」). 이름과 인자는 기본 비서의 쇼핑
 * 주문 설계와 함께 정했다. 읽은 결과는 {@code payment_orders_report} 로 돌아온다. 커밋 뒤 트랜잭션 밖에서 부른다.
 *
 * @see com.bifos.assistant.connector.payment.application.PaymentContinuations
 */
public interface PaymentOrderLookup {

    /** @param sources 인증 넘기기면 결제 내역과 주문 내역, 주문서 넘기기면 주문 내역 */
    void request(Long rootId, Set<PaymentOrderReport.Source> sources);
}
