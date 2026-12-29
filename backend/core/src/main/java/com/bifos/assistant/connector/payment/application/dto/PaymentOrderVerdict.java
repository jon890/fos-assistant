package com.bifos.assistant.connector.payment.application.dto;

import com.bifos.assistant.connector.payment.domain.PaymentOrderMatch;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;

/**
 * 결제 내역 판정 모델의 답이다(docs/features/connectors/payment-handoff/design.md 의 「내역 대조와 날짜만 보이는 주문」). 판정이 실패하거나 답의 모양이
 * 틀리면 애매다.
 *
 * @param result 있음, 없음, 애매 가운데 하나
 * @param matchedLine 있음일 때 모델이 고른 내역 줄의 번호(1부터). 없으면 null 이다. 금액은 모델이 옮긴 값이 아니라 서버가 이 줄에서 읽는다
 * @param matchedOrder 있음일 때 그 줄과 같다고 본 기대 주문의 번호(1부터). 없으면 null 이다. 금액 상한을 이 주문의 승인값으로 좁힌다
 * @param matchedSite 있음일 때 그 주문을 낸 사이트. 모델이 가리지 못했으면 null 이다. 구매 단계 기록과, 찾은 주문이 앞서 고른 것인지 말할 때 쓰고 결제 결과를 바꾸지 않는다
 * @param reason 고른 까닭 한 문장. 내역 글로 만든 글이라 비서에게 돌려줄 때는 외부 글로 감싼다. 없으면 빈 글이다
 * @param unanswered 첫 물음에 답을 받지 못했는가. 참이면 그사이 사람이 일을 멈췄을 수 있어, 적기 전에 멈췄는지 다시 본다
 */
public record PaymentOrderVerdict(PaymentOrderMatch.Result result, Integer matchedLine, Integer matchedOrder, String matchedSite, String reason,
    boolean unanswered) {

    /** 첫 물음에 받은 답이다. */
    public PaymentOrderVerdict(PaymentOrderMatch.Result result, Integer matchedLine, Integer matchedOrder, String matchedSite, String reason) {
        this(result, matchedLine, matchedOrder, matchedSite, reason, false);
    }


    /** 모델이 이 주문으로 고른 내역 줄이다. 고르지 않았거나 번호가 벗어나면 null 이다. */
    public PaymentOrderReport.Line line(PaymentOrderReport report) {
        return matchedLine == null || matchedLine < 1 || matchedLine > report.orders().size() ? null : report.orders().get(matchedLine - 1);
    }


    /** 판정 없이 정해진 결과다. */
    public static PaymentOrderVerdict settled(PaymentOrderMatch.Result result) {
        return new PaymentOrderVerdict(result, null, null, null, "");
    }


    /** 첫 물음에 답을 받지 못한 판정이다. */
    public PaymentOrderVerdict afterUnanswered() {
        return new PaymentOrderVerdict(result, matchedLine, matchedOrder, matchedSite, reason, true);
    }


    public static PaymentOrderVerdict unsure() {
        return new PaymentOrderVerdict(PaymentOrderMatch.Result.AMBIGUOUS, null, null, null, "");
    }
}
