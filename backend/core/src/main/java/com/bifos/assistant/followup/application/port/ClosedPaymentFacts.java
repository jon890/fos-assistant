package com.bifos.assistant.followup.application.port;

import com.bifos.assistant.followup.application.dto.ClosedPayment;
import java.util.Optional;

/**
 * 결제 할 일을 닫은 뒤 그 구매와 다른 구매의 사실을 읽는 포트다. 구현은 {@code connector.payment} 다. 비서가 닫은 구매를 아직 남은 다른 구매로 알고 없는 일을 전하지
 * 않게 한다(docs/features/proactive/attention/flow.md 의 「제안 도구」).
 */
public interface ClosedPaymentFacts {

    /** 할 일을 닫은 커밋 뒤에 부른다. 그 결제 묶음이 없거나 상태를 읽지 못하면 빈 값이다. */
    Optional<ClosedPayment> of(Long userId, Long paymentActionId);
}
