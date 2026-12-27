package com.bifos.assistant.testsupport;

import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 비서가 읽은 내역의 보고를 만든다. 두 내역 모두 비었다고 본 근거를 적어, 줄이 없는 보고도 판정 모델까지 간다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class PaymentReports {

    private static final String SEEN = "내역이 없습니다";
    private static final String RANGE = "전체 기간, 조건 없음";
    public static final List<PaymentOrderReport.EmptyHistory> GROUNDS = List.of(new PaymentOrderReport.EmptyHistory(PaymentOrderReport.Source.ORDERS, SEEN, RANGE),
        new PaymentOrderReport.EmptyHistory(PaymentOrderReport.Source.PAYMENTS, SEEN, RANGE));


    public static PaymentOrderReport read(boolean readable, List<PaymentOrderReport.Line> lines) {
        return read(readable, lines, null, null);
    }


    public static PaymentOrderReport read(boolean readable, List<PaymentOrderReport.Line> lines, Boolean ordersReadable, Boolean paymentsReadable) {
        return new PaymentOrderReport(readable, lines, ordersReadable, paymentsReadable, GROUNDS);
    }


    /** 도구가 포트에 넘기는 보고다. */
    public static PaymentHandoffs.Report handed(boolean readable, List<PaymentHandoffs.Line> lines) {
        return handed(readable, lines, null, null);
    }


    public static PaymentHandoffs.Report handed(boolean readable, List<PaymentHandoffs.Line> lines, Boolean ordersReadable, Boolean paymentsReadable) {
        return new PaymentHandoffs.Report(readable, lines, ordersReadable, paymentsReadable,
            GROUNDS.stream().map(empty -> new PaymentHandoffs.EmptyHistory(empty.source().name(), empty.seenText(), empty.viewedRange())).toList());
    }
}
