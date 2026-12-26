package com.bifos.assistant.connector.payment.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.payment.domain.PaymentOrderMatch.Result;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport.Source;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OrderChecksTest {

    @Test
    @DisplayName("주문 줄이나 결제 줄을 보고도 정하지 못한 내역만 다시 읽어도 바뀌지 않게 남기고, 줄이 없거나 읽지 못한 내역은 다시 읽게 한다")
    void keepsOnlyUndecidedLines() {
        assertThat(OrderChecks.undecided(Result.AMBIGUOUS, report(Source.ORDERS))).as("애매한 주문 줄").isTrue();
        assertThat(OrderChecks.undecided(Result.AMBIGUOUS, report(Source.PAYMENTS))).as("애매한 결제 줄").isTrue();
        assertThat(OrderChecks.undecided(Result.PAYMENT_FOUND, report(Source.PAYMENTS))).as("찾은 결제 내역").isTrue();
        assertThat(OrderChecks.undecided(Result.AMBIGUOUS, new PaymentOrderReport(true, List.of(), true, true))).as("줄이 없는 애매함").isFalse();
        assertThat(OrderChecks.undecided(Result.UNREADABLE, new PaymentOrderReport(false, List.of(), false, false))).as("읽지 못함").isFalse();
    }


    private static PaymentOrderReport report(Source source) {
        return new PaymentOrderReport(true, List.of(new PaymentOrderReport.Line("컵", 19400L, 1, Instant.EPOCH, null, source, "CONFIRMED")), true, true);
    }
}
