package com.bifos.assistant.connector.payment.domain;

import java.util.Objects;

/**
 * 완료로 확인한 결제를 누가 냈는지와 확인한 금액이다. 서버의 기록으로 아는 것만 담는다.
 *
 * @param payer 결제를 낸 쪽. 기록으로 가릴 수 없으면 {@code UNKNOWN} 이다
 * @param submitted 사람이 승인한 대로 비서가 결제를 제출한 기록이 있는가
 * @param amountKrw 내역에서 이 주문으로 고른 줄의 금액. 내역으로 확인하지 않았거나 금액이 보이지 않으면 null 이다
 * @param approvedKrw 그 금액과 견줄, 사람이 승인한 금액. 승인한 금액이 없는 결제거나 모르면 null 이다
 * @param earlier 완료로 확인한 제출보다 앞선 시도들의 결과. 한 번만 제출했거나 횟수를 기록하지 않는 결제면 null 이다
 */
public record PaymentSettlement(Payer payer, boolean submitted, Long amountKrw, Long approvedKrw, Earlier earlier) {

    public enum Payer {
        /** 사람이 승인한 대로 비서가 제출했다. */
        ASSISTANT,
        /** 사람이 넘겨받은 화면에서 냈다. */
        PERSON,
        UNKNOWN
    }

    /** 앞선 시도들의 결과다. 비서가 읽는 사실을 함께 갖는다. */
    public enum Earlier {
        /** 앞 시도마다 결제되지 않은 것을 확인하고 다시 제출했다. */
        UNPAID("앞 시도는 결제되지 않은 것을 내역에서 확인하고 다시 제출했다. 사용자에게도 이 사실을 알리고, 한 번만 시도했거나 다시 결제하지 않았다고 전하지 않는다."),
        /** 결과를 확인하지 못한 앞 시도가 있다. 그 주문은 내역에 늦게 나타날 수 있어, 비서가 내역을 한 번 더 보고 중복이 없다고 전하지 않게 한다. */
        UNKNOWN("앞 시도의 결과는 확인하지 못했다. 그 주문은 내역에 늦게 나타날 수 있어, 지금 내역에 한 건만 보여도 중복 결제가 없다고 전하지 않는다. 이것을 가리려고 내역을 다시 열지 않는다. "
            + "사용자에게는 중복으로 결제됐을 수 있으니 주문 내역에서 중복 결제가 없는지 봐 달라고 알린다.");


        private final String fact;


        Earlier(String fact) {
            this.fact = fact;
        }


        public String fact() {
            return fact;
        }
    }


    public PaymentSettlement {
        Objects.requireNonNull(payer);
    }


    public PaymentSettlement(Payer payer, boolean submitted, Long amountKrw, Long approvedKrw) {
        this(payer, submitted, amountKrw, approvedKrw, null);
    }


    public PaymentSettlement after(Earlier attempts) {
        return new PaymentSettlement(payer, submitted, amountKrw, approvedKrw, attempts);
    }


    /** 실제 금액이 승인한 금액보다 크면 완료를 알리는 글에 덧붙일 사실이다. 아니면 빈 글이다. */
    public String over() {
        return amountKrw == null || approvedKrw == null || amountKrw <= approvedKrw ? ""
            : String.format(" 실제 금액은 %,d원으로, 승인한 %,d원보다 %,d원 많다. 사용자에게 실제 금액과 차이를 함께 알린다.", amountKrw, approvedKrw, amountKrw - approvedKrw);
    }


    /** 결과를 사용자에게 전하는 비서가 읽는 사실이다. */
    public String fact() {
        String seen = amountKrw == null ? "" : " 내역에서 확인한 금액은 " + String.format("%,d", amountKrw) + "원이다.";
        return switch (payer) {
            case ASSISTANT -> "사람이 승인한 대로 비서가 제출한 결제다.";
            case PERSON -> "사람이 넘겨받은 화면에서 낸 결제고, 비서가 제출한 결제가 아니다.";
            case UNKNOWN -> (submitted ? "비서가 결제를 제출한 기록은 있지만, " : "") + "이 주문을 비서가 냈는지 사람이 냈는지는 기록으로 알 수 없다. 짐작해서 전하지 않는다.";
        } + seen + over();
    }
}
