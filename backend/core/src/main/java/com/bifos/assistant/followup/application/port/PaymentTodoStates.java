package com.bifos.assistant.followup.application.port;

import java.util.Collection;
import java.util.Set;

/**
 * 결제 할 일이 가리키는 결제 묶음이 "지금 하기" 를 받을 수 있는지 읽는 포트다. 구현은 {@code connector.payment} 다. {@code followup} 은 결제 묶음을 모르므로
 * 할 일 응답의 {@code paymentResumable} 칸을 이 포트로 채운다(docs/features/connectors/payment-handoff/design.md 의 「화면(PR3)」).
 */
public interface PaymentTodoStates {

    /** 주어진 결제 묶음 첫 줄 번호 가운데 묶음이 할 일로 내려가 있어(DEFERRED) "지금 하기" 를 받을 수 있는 번호다. */
    Set<Long> resumable(Collection<Long> paymentActionIds);
}
