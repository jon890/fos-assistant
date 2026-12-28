package com.bifos.assistant.connector.payment.application.dto;

/**
 * 넘긴 결제 화면을 판단한 결과다. 완료가 아니면 보이는 값은 비어 있을 수 있다(docs/features/connectors/payment-handoff/design.md 의 「화면 판단(REQ1)」).
 *
 * @param paidKrw 완료 화면에 보인 결제 금액. 보이지 않으면 null
 * @param quantity 화면에 보인 수량. 보이지 않으면 null
 */
public record PaymentJudgement(Screen screen, boolean productMatches, Long paidKrw, Integer quantity) {

    /** 보이는 값 없이 화면 상태만 있는 판단이다. */
    public static PaymentJudgement of(Screen screen) {
        return new PaymentJudgement(screen, false, null, null);
    }


    /** 화면 상태다. 판단이 실패해도 {@code UNREADABLE} 이다. {@code ORDERS} 는 결제를 보낸 탭을 볼 때만 나온다. */
    public enum Screen {
        COMPLETED,
        EXPIRED,
        ACTIVE,
        ORDERS,
        UNREADABLE
    }
}
