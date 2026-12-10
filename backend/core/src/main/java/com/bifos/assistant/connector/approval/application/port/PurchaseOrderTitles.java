package com.bifos.assistant.connector.approval.application.port;

import java.util.Optional;

/**
 * 최종 결제 승인 카드가 보인 상품 이름을 읽는다(docs/features/connectors/purchase-flow/design.md 의 「인증 뒤 주문 확인」).
 *
 * <p>카드는 위 하위 기능 {@code connector.offer} 가 봉인해 갖는다. 결제 결과 확인은 이 포트로만 그 이름을 읽는다.
 */
public interface PurchaseOrderTitles {

    /** 그 사용자의 그 카드가 마지막으로 보인 주문서의 상품 이름이다. 카드나 주문서를 읽지 못하면 빈 값이다. */
    Optional<String> title(Long userId, Long productOfferId);
}
