package com.bifos.assistant.connector.payment.application.dto;

import java.util.List;
import java.time.ZoneId;
import java.time.Instant;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentApproval;
import com.bifos.assistant.connector.payment.domain.PaymentOrderMatch;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;

/**
 * 결제 내역 판정 모델의 답이다(docs/features/connectors/payment-handoff/design.md 의 「내역 대조와 날짜만 보이는 주문」). 판정이 실패하거나 답의 모양이
 * 틀리면 애매다.
 *
 * @param result 있음, 없음, 애매 가운데 하나
 * @param matchedLine 있음일 때 모델이 고른 내역 줄의 번호(1부터). 없으면 null 이다. 금액은 모델이 옮긴 값이 아니라 서버가 이 줄에서 읽는다
 * @param matchedOrder 있음일 때 그 줄과 같다고 본 기대 주문의 번호(1부터). 없으면 null 이다. 금액 상한을 이 주문의 승인값으로 좁힌다
 * @param matchedSite 있음일 때 그 주문을 낸 사이트. 모델이 가리지 못했으면 null 이다. 구매 단계 기록에만 쓰고 결제 결과를 바꾸지 않는다
 * @param twin 고른 줄과 똑같아 보이는 주문이 더 있고 다른 주문이라고 가리지 못했는가. 두 번 결제됐을 수 있다
 * @param reason 고른 까닭 한 문장. 내역 글로 만든 글이라 비서에게 돌려줄 때는 외부 글로 감싼다. 없으면 빈 글이다
 */
public record PaymentOrderVerdict(PaymentOrderMatch.Result result, Integer matchedLine, Integer matchedOrder, String matchedSite, boolean twin, String reason) {

    /** 서버가 받아들이는 결과다({@link PaymentOrderMatch#accepted}). 똑같아 보이는 주문을 가리지 못했으면 확정하지 않는다. */
    public PaymentOrderMatch.Result accepted(PaymentFlow flow, List<PaymentApproval> approvals, PaymentOrderReport report, Instant receivedAt, ZoneId zone) {
        return twin ? PaymentOrderMatch.Result.AMBIGUOUS : PaymentOrderMatch.accepted(flow, approvals, report, result, matchedLine, matchedOrder, receivedAt, zone);
    }


    public PaymentOrderVerdict withTwin() {
        return new PaymentOrderVerdict(result, matchedLine, matchedOrder, matchedSite, true, reason);
    }


    /** 모델이 이 주문으로 고른 내역 줄이다. 고르지 않았거나 번호가 벗어나면 null 이다. */
    public PaymentOrderReport.Line line(PaymentOrderReport report) {
        return matchedLine == null || matchedLine < 1 || matchedLine > report.orders().size() ? null : report.orders().get(matchedLine - 1);
    }


    /** 판정 없이 정해진 결과다. */
    public static PaymentOrderVerdict settled(PaymentOrderMatch.Result result) {
        return new PaymentOrderVerdict(result, null, null, null, false, "");
    }


    public static PaymentOrderVerdict unsure() {
        return new PaymentOrderVerdict(PaymentOrderMatch.Result.AMBIGUOUS, null, null, null, false, "");
    }
}
