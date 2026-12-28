package com.bifos.assistant.connector.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.testsupport.PaymentReports;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport.Line;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport.Source;
import com.bifos.assistant.connector.payment.domain.PaymentOrderMatch.Result;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.InstanceOfAssertFactories;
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


    private static Optional<Result> settled(PaymentFlow flow, PaymentOrderReport report) {
        return PaymentOrderMatch.settled(flow, List.of(), report);
    }


    @Test
    @DisplayName("제출 횟수는 두 번 이상일 때만 적고, 누르기 전에 멈춘 시도는 세지 않는다")
    void submitCount() {
        var once = submitted();
        assertThat(once.submitCountFact()).isEmpty();
        var next = once.choice().current();
        var twice = once.withPhase(PaymentPhase.REOPENING).sendingAgain(next);
        assertThat(twice.submitCountFact()).isEqualTo("결제를 2번 제출했다. ");
        assertThat(twice.withPhase(PaymentPhase.UNKNOWN).submitCountFact()).isEqualTo("결제를 2번 제출했다. ");
        assertThat(twice.notSent().submitCountFact()).isEmpty();
    }


    @Test
    @DisplayName("보낸 결제의 탭에서 본 주소는 결제됐는지 모르는 마지막 시도에 적어, 마지막 시도만 결제되지 않은 것을 확인했어도 기억에 남는다")
    void remembersScreenOnUnsureAttempt() {
        var once = submitted().seen("B1", "first");
        var twice = once.withPhase(PaymentPhase.REOPENING).sendingAgain(once.choice().current()).seen("B1", "second");
        assertThat(twice.choice().unsureAddresses("B1")).get().asInstanceOf(InstanceOfAssertFactories.collection(String.class)).containsExactlyInAnyOrder("first", "second");

        var lastUnpaid = twice.unpaid(true).seen("B1", "third");
        assertThat(lastUnpaid.choice().unsureAddresses("B1")).get().asInstanceOf(InstanceOfAssertFactories.collection(String.class)).containsExactlyInAnyOrder("first", "third");
        assertThat(once.unpaid(true).seen("B1", "late").choice().unsureAddresses("B1")).as("모두 결제되지 않은 것을 확인했다").isEmpty();
    }


    @Test
    @DisplayName("앞 시도마다 결제되지 않은 것을 확인한 기록이 있고 이번 결제가 마지막 시도의 것일 때만 앞 시도가 결제되지 않았다고 본다")
    void earlierAttempts() {
        var once = submitted().withPhase(PaymentPhase.REOPENING);
        var next = once.choice().current();
        assertThat(once.unpaid(true).choice().earlier(true)).as("한 번 제출").isNull();
        assertThat(once.unpaid(true).sendingAgain(next).choice().earlier(true)).isEqualTo(PaymentSettlement.Earlier.UNPAID);
        assertThat(once.unpaid(true).sendingAgain(next).choice().earlier(false)).isEqualTo(PaymentSettlement.Earlier.UNKNOWN);
        assertThat(once.sendingAgain(next).choice().earlier(true)).as("확인한 기록이 없음").isEqualTo(PaymentSettlement.Earlier.UNKNOWN);
        assertThat(once.unpaid(true).unpaid(false).sendingAgain(next).choice().earlier(true)).as("기록을 지움").isEqualTo(PaymentSettlement.Earlier.UNKNOWN);
        var third = once.unpaid(true).choice().append(next).append(next);
        assertThat(third.earlier(true)).as("둘째 시도의 결과를 모름").isEqualTo(PaymentSettlement.Earlier.UNKNOWN);
    }


    @Test
    @DisplayName("사람이 화면에서 결제하는 주문서처럼 제출을 기록하지 않는 결제는 횟수를 적지 않는다")
    void submitCountUnrecorded() {
        assertThat(PaymentFlow.orderSheet(new PaymentFlow.Scope(1L, 2L), NOW, null).submitCountFact()).isEmpty();
    }


    @Test
    @DisplayName("주문 내역을 읽지 못했거나 읽기 표시가 없거나 readable 과 어긋나면 판정 없이 읽지 못함이다")
    void unreadableWithoutJudging() {
        var flow = submitted();
        for (var report : List.of(new PaymentOrderReport(true, List.of(order("A", 18900, "ORDER_TOTAL"))),
            new PaymentOrderReport(false, List.of(), false, true), new PaymentOrderReport(true, List.of(), true, false),
            new PaymentOrderReport(true, List.of(), false, false))) {
            assertThat(settled(flow, report)).contains(Result.UNREADABLE);
        }
    }


    @Test
    @DisplayName("두 내역을 모두 읽고 비었다고 본 근거를 적었을 때만 판정 모델에 묻고, 결제 내역을 못 읽었으면 근거를 적은 빈 주문 내역도 읽지 못함이다")
    void emptyHistory() {
        var flow = submitted();
        assertThat(settled(flow, PaymentReports.read(true, List.of(), true, true))).isEmpty();
        assertThat(settled(flow, PaymentReports.read(false, List.of(), true, false))).contains(Result.UNREADABLE);
        assertThat(settled(flow, new PaymentOrderReport(true, List.of(order("A", 18900, "ORDER_TOTAL")), true, true))).isEmpty();
    }


    @Test
    @DisplayName("결제 내역을 읽지 못했으면 판정 모델의 없음을 읽지 못함으로 바꿔 다시 누르지 않는다. 둘 다 읽었고 금액이 다른 주문뿐이면 없음을 받는다")
    void noneNeedsBothHistories() {
        var flow = submitted();
        var ordersOnly = new PaymentOrderReport(false, List.of(order("A", 18900, "ORDER_TOTAL")), true, false);
        assertThat(PaymentOrderMatch.accepted(flow, List.of(), ordersOnly, Result.NONE, null, null, NOW.plusSeconds(120), ZoneId.of("Asia/Seoul"))).isEqualTo(Result.UNREADABLE);
        assertThat(PaymentOrderMatch.accepted(flow, List.of(), ordersOnly, Result.FOUND, 1, 1, NOW.plusSeconds(120), ZoneId.of("Asia/Seoul"))).isEqualTo(Result.FOUND);
        assertThat(PaymentOrderMatch.accepted(flow, List.of(), ordersOnly, Result.AMBIGUOUS, null, null, NOW.plusSeconds(120), ZoneId.of("Asia/Seoul"))).isEqualTo(Result.AMBIGUOUS);
        var both = PaymentReports.read(true, List.of(order("A", 5000, "ORDER_TOTAL")), true, true);
        assertThat(PaymentOrderMatch.accepted(flow, List.of(), both, Result.NONE, null, null, NOW.plusSeconds(120), ZoneId.of("Asia/Seoul"))).isEqualTo(Result.NONE);
    }


    @Test
    @DisplayName("마지막 선택의 있음도 고른 줄의 금액이 사람이 맡긴 금액을 넘으면 완료가 아니라 애매다")
    void foundNeedsAmountWithinChoice() {
        var over = new PaymentOrderReport(true, List.of(order("A", 18901, "ORDER_TOTAL")), true, true);
        assertThat(PaymentOrderMatch.accepted(submitted(), List.of(), over, Result.FOUND, 1, 1, NOW.plusSeconds(120), ZoneId.of("Asia/Seoul"))).isEqualTo(Result.AMBIGUOUS);
    }


    @Test
    @DisplayName("마지막 선택은 고른 줄이 주문 내역일 때만 완료다. 포인트를 쓴 주문은 포인트를 빼기 전 주문 금액만 보여도 완료다")
    void foundNeedsOrdersLine() {
        var payment = new Line("가게", 16900L, null, NOW.plusSeconds(5), null, Source.PAYMENTS, "승인");
        var both = new PaymentOrderReport(true, List.of(payment, order("A", 18900, "ORDER_TOTAL")), true, true);
        assertThat(PaymentOrderMatch.accepted(submitted(), List.of(), both, Result.FOUND, 1, 1, NOW.plusSeconds(120), ZoneId.of("Asia/Seoul"))).as("결제 내역 줄").isEqualTo(Result.AMBIGUOUS);
        assertThat(PaymentOrderMatch.accepted(submitted(), List.of(), both, Result.FOUND, 2, 1, NOW.plusSeconds(120), ZoneId.of("Asia/Seoul"))).as("주문 내역 줄").isEqualTo(Result.FOUND);
    }


    @Test
    @DisplayName("다시 제출한 시도가 있으면 판정 기대값에 앞선 시도까지 시도마다 옵션, 주문 합계, 청구액, 전송 시각을 담고 재시도 표시를 유지한다")
    void keepsAttempts() {
        var flow = submitted();
        var attempt = new ChoicePayment.Attempt(UUID.randomUUID(), flow.choice().current().offerId(), 5, NOW.plusSeconds(50),
            "컵", "가게", List.of("색 흰색"), 1, 2000, "카드 •••• 1234", "집", 19400, 17400);
        var retry = flow.withPhase(PaymentPhase.REOPENING).sendingAgain(attempt);
        var expected = PaymentOrderMatch.expected(retry, List.of(), PaymentSites.NONE, List.of(), ZoneOffset.UTC);
        assertThat(expected).containsEntry("kind", "LAST_CHOICE").containsEntry("since", "2026-12-14T04:00Z");
        assertThat(expected.get("orders")).isEqualTo(List.of(
            Map.of("order", 1, "product", "컵", "options", List.of("색 흰색"), "quantity", 1, "orderTotalKrw", 18900L, "chargeKrw", 16900L, "sentAt", "2026-12-14T04:00Z"),
            Map.of("order", 2, "product", "컵", "options", List.of("색 흰색"), "quantity", 1, "orderTotalKrw", 19400L, "chargeKrw", 17400L, "sentAt", "2026-12-14T04:00:50Z")));
        var withSites = PaymentOrderMatch.expected(retry, List.of(), new PaymentSites(List.of("example.com", ""), Set.of("example.net")), List.of(), ZoneOffset.UTC);
        assertThat((List<?>)withSites.get("orders")).as("정한 사이트만 시도에 담는다").extracting(order -> (Object)((Map<?, ?>)order).get("site"))
            .containsExactly("example.com", null);
        assertThat(withSites.keySet()).as("읽은 사이트는 판정에 주지 않는다").isEqualTo(expected.keySet());
        assertThat(retry.resumedLookup(NOW).retried()).isTrue();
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
