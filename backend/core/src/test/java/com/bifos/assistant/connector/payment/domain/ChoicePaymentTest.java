package com.bifos.assistant.connector.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneOffset;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport.Line;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport.Source;
import com.bifos.assistant.connector.payment.domain.PaymentOrderMatch.Result;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ChoicePaymentTest {
    private static final Instant NOW = Instant.parse("2026-12-14T04:00:00Z");


    private static PaymentFlow submitted() {
        return submitted(NOW);
    }


    private static PaymentFlow submitted(Instant at) {
        var attempt = new ChoicePayment.Attempt(UUID.randomUUID(), UUID.randomUUID(), 4, at, "컵", "가게", List.of("색 흰색"), 1, 2000, "카드 •••• 1234", "집", 18900, 16900);
        return PaymentFlow.submitting(new PaymentFlow.Scope(1L, 2L), attempt);
    }


    private static Line order(String key, long amount, String kind) {
        return new Line("컵", amount, 1, NOW.plusSeconds(5), null, Source.ORDERS, "CONFIRMED", key, List.of("색 흰색"), kind);
    }


    private static Result match(PaymentFlow flow, Line... lines) {
        return PaymentOrderMatch.decide(flow, List.of(), new PaymentOrderReport(true, List.of(lines), true, true), ZoneOffset.UTC);
    }


    @Test
    @DisplayName("분이나 초 단위 표시와 시계 차이로 제출보다 5분까지 앞서 보이는 내역은 완료와 재제출을 모두 막는다")
    void sameSecondMayIncludeSubmission() {
        var flow = submitted(NOW.plusMillis(500));
        var order = new Line("컵", 18900L, 1, NOW, null, Source.ORDERS, "CONFIRMED", "A", List.of("색 흰색"), "ORDER_TOTAL");
        var payment = new Line("가게", 16900L, null, NOW, null, Source.PAYMENTS, "승인");
        assertThat(match(flow, order)).isEqualTo(Result.AMBIGUOUS);
        assertThat(match(flow, payment)).isEqualTo(Result.AMBIGUOUS);
        assertThat(match(flow, order, payment)).isEqualTo(Result.AMBIGUOUS);
        var minuteOnly = submitted(NOW.plusSeconds(10));
        assertThat(match(minuteOnly, order)).isEqualTo(Result.AMBIGUOUS);
        assertThat(match(minuteOnly, payment)).isEqualTo(Result.AMBIGUOUS);
        var slowClock = submitted(NOW.plusSeconds(4));
        assertThat(match(slowClock, order, payment)).isEqualTo(Result.AMBIGUOUS);
        assertThat(match(submitted(NOW.plusSeconds(300)), order, payment)).isEqualTo(Result.AMBIGUOUS);
        assertThat(match(submitted(NOW.plusSeconds(301)), order, payment)).isEqualTo(Result.NONE);
        assertThat(match(flow, order("A", 18900, "ORDER_TOTAL"))).isEqualTo(Result.FOUND);
    }


    @Test
    @DisplayName("주문 합계와 청구액은 각각의 제출 금액으로만 비교하고 두 주문이 겹치면 완료하지 않는다")
    void comparesTypedAmounts() {
        var flow = submitted();
        var order = order("A", 18900, "ORDER_TOTAL");
        assertThat(match(flow, order)).isEqualTo(Result.FOUND);
        assertThat(match(flow, order("B", 16900, "CHARGE"))).isEqualTo(Result.FOUND);
        assertThat(match(flow, order("A", 16900, "ORDER_TOTAL"))).isEqualTo(Result.AMBIGUOUS);
        assertThat(match(flow, order, order("B", 18900, "ORDER_TOTAL"))).isEqualTo(Result.AMBIGUOUS);
        assertThat(match(flow, order("", 18900, "ORDER_TOTAL"))).isEqualTo(Result.AMBIGUOUS);
        assertThat(match(flow, new Line("컵", 18900L, 1, NOW, null, Source.ORDERS, "취소", "A", List.of("색 흰색"), "ORDER_TOTAL"))).isEqualTo(Result.AMBIGUOUS);
    }


    @Test
    @DisplayName("결제 내역만 있거나 주문 시각과 옵션이 빠지면 완료와 재시도를 모두 막는다")
    void partialEvidence() {
        var flow = submitted();
        assertThat(match(flow, new Line("가게", 16900L, null, NOW, null, Source.PAYMENTS, "승인"))).isEqualTo(Result.AMBIGUOUS);
        assertThat(match(flow, new Line("컵", 18900L, 1, null, NOW.atZone(ZoneOffset.UTC).toLocalDate(), Source.ORDERS, "CONFIRMED", "A", List.of(), "ORDER_TOTAL"))).isEqualTo(Result.AMBIGUOUS);
        assertThat(match(flow, new Line("컵", 18900L, 1, NOW, null, Source.ORDERS, "CONFIRMED", "A", null, "ORDER_TOTAL"))).isEqualTo(Result.AMBIGUOUS);
        assertThat(match(flow)).isEqualTo(Result.NONE);
        for (var report : List.of(new PaymentOrderReport(true, List.of()), new PaymentOrderReport(false, List.of(), true, false),
            new PaymentOrderReport(false, List.of(), false, true), new PaymentOrderReport(true, List.of(), true, false))) {
            assertThat(PaymentOrderMatch.decide(flow, List.of(), report, ZoneOffset.UTC)).isEqualTo(Result.UNREADABLE);
        }
    }


    @Test
    @DisplayName("다시 제출한 가격은 그 전송 시각부터 대조하고 앞선 시도의 주문 증거를 유지한다")
    void keepsAttempts() {
        var flow = submitted();
        var attempt = new ChoicePayment.Attempt(UUID.randomUUID(), flow.choice().current().offerId(), 5, NOW.plusSeconds(50),
            "컵", "가게", List.of("색 흰색"), 1, 2000, "카드 •••• 1234", "집", 19400, 17400);
        var retry = flow.withPhase(PaymentPhase.REOPENING).sendingAgain(attempt);
        assertThat(match(retry, order("A", 18900, "ORDER_TOTAL"))).isEqualTo(Result.FOUND);
        assertThat(match(retry, order("B", 19400, "ORDER_TOTAL"))).isEqualTo(Result.AMBIGUOUS);
        assertThat(retry.resumedLookup(new PaymentFlow.Lookup(UUID.randomUUID(), Set.of(Source.ORDERS, Source.PAYMENTS),
            PaymentEntry.RESUME, NOW, false)).retried()).isTrue();
    }


    @Test
    @DisplayName("인증과 조회 상태를 봉인해 다시 읽어도 첫 전송 시각과 주문 조건, 청구액을 잃지 않는다")
    void preservesChoice() {
        var flow = submitted();
        var saved = PaymentFlow.read(flow.handed(null).checking(PaymentEntry.OPEN).finishedWhileChecking().write());
        assertThat(saved.choice()).isEqualTo(flow.choice());
        assertThat(saved.orderSince()).isEqualTo(NOW);
        assertThat(saved.choice().current().chargeKrw()).isEqualTo(16900);
        assertThat(saved.checkFrom()).isEqualTo(PaymentEntry.FINISH);
    }
}
