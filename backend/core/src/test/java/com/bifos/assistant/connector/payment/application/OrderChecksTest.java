package com.bifos.assistant.connector.payment.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.payment.domain.ChoicePayment;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentOrderMatch.Result;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport.Source;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OrderChecksTest {

    private static final Instant SENT = Instant.parse("2026-12-27T03:00:00Z");
    private static final PaymentFlow CUP = PaymentFlow.submitting(new PaymentFlow.Scope(1L, 2L), new ChoicePayment.Attempt(UUID.randomUUID(), UUID.randomUUID(), 1, SENT,
        "달빛 컵", "가게", List.of(), 1, 0, "카드", "집", 19400, 18400));


    @Test
    @DisplayName("주문 줄이나 결제 줄을 보고도 정하지 못한 내역만 다시 읽어도 바뀌지 않게 남기고, 줄이 없거나 읽지 못한 내역은 다시 읽게 한다")
    void keepsOnlyUndecidedLines() {
        assertThat(undecided(Result.AMBIGUOUS, report(line("다른 상품", 1000L, SENT)))).as("읽은 내역의 애매한 줄").isTrue();
        assertThat(undecided(Result.PAYMENT_FOUND, report(line("달빛 컵", 18400L, SENT)))).as("찾은 결제 내역").isTrue();
        assertThat(undecided(Result.AMBIGUOUS, report())).as("줄이 없는 애매함").isFalse();
        assertThat(undecided(Result.UNREADABLE, report())).as("읽지 못함").isFalse();
    }


    @Test
    @DisplayName("내역을 읽지 못했으면 상품과 금액이 모두 다르거나 훨씬 앞선 줄은 다른 주문으로 보아 다시 읽게 하고, 하나라도 맞거나 보이지 않는 줄은 이번 주문일 수 있다고 남긴다")
    void unreadableKeepsOnlyPossibleLines() {
        assertThat(undecided(Result.UNREADABLE, report(line("영화 관람권", 9000L, SENT)))).as("무관한 줄").isFalse();
        assertThat(undecided(Result.UNREADABLE, report(line("달빛 컵", 19400L, SENT.minus(Duration.ofDays(3)))))).as("사흘 앞선 줄").isFalse();
        assertThat(undecided(Result.UNREADABLE, report(line("가게", 18400L, SENT)))).as("금액이 맞는 줄").isTrue();
        assertThat(undecided(Result.UNREADABLE, report(line("달빛 컵 외 1건", 9000L, SENT)))).as("상품이 맞는 줄").isTrue();
        assertThat(undecided(Result.UNREADABLE, report(line("영화 관람권", null, SENT)))).as("금액을 모르는 줄").isTrue();
        assertThat(undecided(Result.UNREADABLE, report(line(null, 9000L, SENT)))).as("상품을 모르는 줄").isTrue();
        assertThat(undecided(Result.UNREADABLE, report(line("영화 관람권", 9000L, SENT), line("가게", 18400L, null)))).as("무관한 줄과 맞을 수 있는 줄").isTrue();
    }


    private static boolean undecided(Result result, PaymentOrderReport report) {
        return OrderChecks.undecided(result, report, CUP, ZoneOffset.UTC);
    }


    private static PaymentOrderReport report(PaymentOrderReport.Line... lines) {
        return new PaymentOrderReport(false, List.of(lines), false, false);
    }


    private static PaymentOrderReport.Line line(String product, Long amount, Instant at) {
        return new PaymentOrderReport.Line(product, amount, 1, at, null, Source.PAYMENTS, "CONFIRMED");
    }
}
