package com.bifos.assistant.connector.payment.application.dto;

import com.bifos.assistant.connector.payment.domain.PaymentFlow;

/**
 * 새 카드에 알릴 앞선 결제다.
 *
 * @param said 결과를 모르는 결제에서 사용자가 화면에 남긴 마지막 응답
 */
public record PriorPayment(PaymentFlow flow, Said said) {

    /** 사용자의 마지막 응답이다. */
    public enum Said {
        /** 결제했다고 했다. */
        PAID,
        /** 화면을 그만뒀다. 결제됐는지는 모른다. */
        LEFT,
        /** 응답을 따로 보지 않았다. 묶음의 상태만 알린다. */
        UNSEEN
    }


    /** 묶음의 상태만으로 알리는 결제다. */
    public static PriorPayment of(PaymentFlow flow) {
        return new PriorPayment(flow, Said.UNSEEN);
    }


    /** 카드의 「결제」 뒤에 붙일 글이다. */
    public String told() {
        return switch (flow.phase()) {
            case TODO_DONE -> "를 마쳤다고 하셨어요.";
            case TODO_CLOSED -> "는 할 일을 닫으셨고, 결제됐는지 확인하지 못했어요.";
            case STOPPED -> "를 그만두셨어요.";
            case DONE, PAYMENT_CONFIRMED -> "를 내역에서 확인했어요.";
            default -> switch (said) {
                case PAID -> "를 마쳤다고 하셨어요.";
                case LEFT -> "를 하다가 화면을 그만두셨고, 결제됐는지 확인하지 못했어요.";
                case UNSEEN -> switch (flow.phase()) {
                    case DEFERRED -> "를 나중에 하기로 하셨어요.";
                    case HANDED -> " 카드도 열려 있어요.";
                    default -> " 결과를 아직 확인하지 못했어요.";
                };
            };
        };
    }
}
