package com.bifos.assistant.connector.payment.domain;

import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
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
        /** 넘긴 화면에서 비서가 결제하지 않은 것만 안다. 사람이 그 화면에서 냈는지, 넘기기 전에 있던 주문인지는 모르고, 앞서 비서가 낸 주문일 수도 있다. */
        NOT_ASSISTANT,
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


    /**
     * 주문서를 사람에게 넘긴 결제다. 비서는 결제 단추를 누르지 않으므로, 찾은 주문이 넘긴 뒤에 들어간 것이 분명할 때만 사람이 냈다고 본다. 시각이 보이지 않거나 넘긴 날의 날짜만 보이면
     * 넘기기 전에 있던 주문일 수 있어 넘긴 화면에서 비서가 결제하지 않았다는 것만 남긴다.
     *
     * @param line 내역에서 이 주문으로 고른 줄. 내역으로 확인하지 않았으면 null
     */
    public static PaymentSettlement ofSheet(PaymentOrderReport.Line line, Instant handedAt, ZoneId zone) {
        // 내역의 시각은 분까지만 보일 수 있다
        boolean after = line != null && (line.orderedAt() != null ? !line.orderedAt().isBefore(handedAt.truncatedTo(ChronoUnit.MINUTES))
            : line.orderedOn() != null && line.orderedOn().isAfter(handedAt.atZone(zone).toLocalDate()));
        return new PaymentSettlement(after ? Payer.PERSON : Payer.NOT_ASSISTANT, false, line == null ? null : line.amountKrw(), null);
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
            // 방금 직접 결제한 사용자에게 누가 냈는지 모른다고 전하지 않게, 아는 것과 모르는 것을 나눠 적는다
            case NOT_ASSISTANT -> "이번에 넘긴 화면에서 비서가 결제를 제출한 기록은 없다. 사용자가 넘겨받은 화면에서 낸 결제일 수도, 화면을 넘기기 전부터 있던 주문일 수도 있어 어느 쪽인지는 기록으로 알 수 없다. "
                + "사용자에게는 주문이 확인됐고, 이번에 넘긴 화면에서는 비서가 대신 결제하지 않았다고 전한다.";
            case UNKNOWN -> (submitted ? "비서가 결제를 제출한 기록은 있지만, " : "") + "이 주문을 비서가 냈는지 사람이 냈는지는 기록으로 알 수 없다. 짐작해서 전하지 않는다.";
        } + seen + over();
    }
}
