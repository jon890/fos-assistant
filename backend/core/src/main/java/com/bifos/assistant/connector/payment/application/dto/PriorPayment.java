package com.bifos.assistant.connector.payment.application.dto;

import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;

/**
 * 새 카드에 알릴 앞선 결제다.
 *
 * @param left 닫히지 않은 결제에서 사용자가 마지막 화면을 그만뒀는가. 결제됐는지는 모른다
 */
public record PriorPayment(PaymentFlow flow, boolean left) {
    /** 사용자가 끝냄이나 그만둠으로 닫은 결제다. */
    public static PriorPayment closed(PaymentFlow flow) {
        return new PriorPayment(flow, false);
    }


    /** 카드에 적을 사용자의 응답이다. */
    public String told() {
        if (left && !flow.phase().closedByUser()) {
            return "하다가 화면을 그만두셨고, 결제됐는지 확인하지 못했어요.";
        }
        return flow.phase() == PaymentPhase.STOPPED ? "그만두셨어요." : "마쳤다고 하셨어요.";
    }
}
