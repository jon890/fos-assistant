package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.orchestration.subtask.domain.OrderDoubt;
import com.bifos.assistant.testsupport.OwnCasesOnly;
import com.bifos.assistant.testsupport.PaymentReports;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 완료로 확인한 결제를 전하는 비서에게 제출 횟수와 앞 시도의 결과를 바르게 주는지 본다. 준비 코드는 {@link ChoiceSubmissionTest} 의 것을 쓴다. */
@ExtendWith(OwnCasesOnly.class)
class PaymentAttemptsToldTest extends ChoiceSubmissionTest {

    private static final String TWICE = "결제를 2번 제출했다";
    private static final String UNPAID = "앞 시도는 결제되지 않은 것을 내역에서 확인하고 다시 제출했다";
    private static final String UNKNOWN = "앞 시도의 결과는 확인하지 못했다";
    private static final String NOT_CLEARED = "한 건만 보여도 중복 결제가 없다고 전하지 않는다";


    @Test
    @DisplayName("한 번 제출해 완료로 확인한 결제에는 제출 횟수와 앞 시도의 글을 적지 않는다")
    void submittedOnceTellsNoAttempts() {
        approvedOnTab();
        assertThat(pay()).isTrue();
        foundOrder(seen("컵", 18900L));

        assertThat(paymentFact()).contains("사람이 승인한 대로 비서가 제출한 결제다").doesNotContain("번 제출했다", "앞 시도");
    }


    @Test
    @DisplayName("첫 결제가 만료돼 결제되지 않은 것을 확인하고 다시 제출해 완료했으면, 두 번 제출했고 앞 시도는 결제되지 않았다고 적는다")
    void submittedAgainAfterConfirmedUnpaid() {
        submittedAgain();
        foundOrder(seen("컵", 18900L));

        assertThat(paymentFact()).contains("결제 완료로 닫았다", TWICE, UNPAID).doesNotContain(UNKNOWN);
    }


    @Test
    @DisplayName("두 번 제출한 뒤 찾은 주문이 마지막 제출보다 앞서면, 앞 시도의 결과를 확인하지 못했다고 적고 중복 결제가 없는지 봐 달라고 알리게 한다")
    void earlierOrderLeavesAttemptsUnknown() {
        Instant first = clock.instant();
        submittedAgain();
        foundOrder(at(first.plusSeconds(90)));

        assertThat(paymentFact()).contains(TWICE, UNKNOWN, NOT_CLEARED, "중복 결제가 없는지").doesNotContain(UNPAID);
    }


    @Test
    @DisplayName("두 번 제출한 뒤 찾은 주문의 시각이 내역에 보이지 않으면, 앞 시도의 결과를 확인하지 못했다고 적는다")
    void orderWithoutTimeLeavesAttemptsUnknown() {
        submittedAgain();
        foundOrder(at(null));

        assertThat(paymentFact()).contains(TWICE, UNKNOWN).doesNotContain(UNPAID);
    }


    @Test
    @DisplayName("앞 시도의 주문일 수 있는 줄이 나와 승인을 거둔 뒤 사용자가 다른 주문이라고 고르고 새로 승인해 제출했으면, 완료로 확인해도 앞 시도의 결과를 확인하지 못했다고 적는다")
    void withdrawnApprovalLeavesAttemptUnknown() {
        loginCardDone(loginCardViewedWhileReopening());
        judgeRuns.answer("{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": 1, \"reason\": \"테스트 판정\"}");
        assertThat(checked(true, Stream.of("one", "two").map(key -> new PaymentHandoffs.Line("컵", 18900L, 1, clock.instant(), null, "ORDERS", "CONFIRMED", key, List.of(),
            "ORDER_TOTAL")).toList())).contains("앞선 승인을 거뒀다");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REAPPROVING);
        clock.advance(Duration.ofMinutes(1));
        picksDoubt(OrderDoubt.Answer.OTHER);
        approvesAgain();
        if (!pay()) {
            assertThat(checked(true, List.of())).contains("이 주문이 없다");
            assertThat(pay()).as(refusal).isTrue();
        }
        foundOrder(line(clock.instant(), "ORDERS", "new"));

        assertThat(paymentFact()).contains(TWICE, UNKNOWN).doesNotContain(UNPAID);
    }


    @ParameterizedTest(name = "판정이 고른 줄: {0}")
    @ValueSource(ints = {1, 2})
    @DisplayName("두 번 제출한 뒤 두 시도의 주문이 내역에 모두 보이면, 어느 줄을 골랐든 앞 시도가 결제되지 않았다고 적지 않고 중복 결제가 없는지 봐 달라고 알리게 한다")
    void bothOrdersSeenLeaveAttemptsUnknown(int picked) {
        Instant first = clock.instant();
        submittedAgain();
        foundAmong(picked, line(first.plusSeconds(90), "ORDERS", "one"), line(clock.instant(), "ORDERS", "two"));

        assertThat(paymentFact()).contains(TWICE, UNKNOWN, NOT_CLEARED, "중복 결제가 없는지").doesNotContain(UNPAID);
    }


    @Test
    @DisplayName("다시 제출한 주문 하나가 주문 내역과 결제 내역에 한 줄씩 보이면, 주문이 둘이라고 보지 않고 앞 시도는 결제되지 않았다고 적는다")
    void sameOrderInBothHistoriesKeepsUnpaid() {
        submittedAgain();
        foundAmong(1, line(clock.instant(), "ORDERS", "one"), line(clock.instant(), "PAYMENTS", null));

        assertThat(paymentFact()).contains(TWICE, UNPAID).doesNotContain(UNKNOWN);
    }


    @Test
    @DisplayName("다시 제출한 주문을 찾았어도 결제 내역에 앞 시도 때의 결제가 있으면, 앞 시도의 결과를 확인하지 못했다고 적는다")
    void earlierPaymentLeavesAttemptsUnknown() {
        Instant first = clock.instant();
        submittedAgain();
        foundAmong(1, line(clock.instant(), "ORDERS", "one"), line(first.plusSeconds(90), "PAYMENTS", null));

        assertThat(paymentFact()).contains(TWICE, UNKNOWN).doesNotContain(UNPAID);
    }


    @Test
    @DisplayName("새로 고르는 동안 사람이 앞 결제 화면을 열었으면, 새로 승인해 완료해도 앞 시도가 결제되지 않았다고 적지 않는다")
    void openedEarlierScreenLeavesAttemptUnknown() {
        submittedAndChoosingAgain();
        openScreen(handoff().publicId());
        clock.advance(Duration.ofMinutes(1));
        closeScreen();
        paidWithNewChoice();
        foundOrder(seen("컵", 18900L));

        assertThat(paymentFact()).contains(TWICE, UNKNOWN).doesNotContain(UNPAID);
    }


    @Test
    @DisplayName("새로 고르는 동안 앞 결제 화면을 열지 않았으면, 새로 승인해 완료했을 때 앞 시도는 결제되지 않았다고 적는다")
    void newChoiceKeepsUnpaid() {
        submittedAndChoosingAgain();
        paidWithNewChoice();
        foundOrder(seen("컵", 18900L));

        assertThat(paymentFact()).contains(TWICE, UNPAID).doesNotContain(UNKNOWN);
    }


    @Test
    @DisplayName("두 번 제출한 뒤 세 번째로 결제하기 전의 내역 확인에서 주문을 찾으면, 두 번 제출했고 앞 시도의 결과는 확인하지 못했다고 적는다")
    void orderFoundBeforeThirdSubmissionLeavesAttemptsUnknown() {
        submittedAndChoosingAgain();
        approvesAgain();
        assertThat(click(order("컵", 0, 18900, true), true)).as(refusal).isTrue();
        clock.advance(Duration.ofMinutes(31));
        empty(expired());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REAPPROVING);
        approvesAgain();
        otherScreenReturned();
        assertThat(pay()).as("내역을 확인하기 전").isFalse();
        judged(1);
        assertThat(checked(true, List.of(seen("컵", 18900L)))).contains("이미 주문됐다고 알린다");

        assertThat(flow().choice().attempts()).hasSize(2);
        assertThat(paymentFact()).contains(TWICE, UNKNOWN, NOT_CLEARED, "중복 결제가 없는지").doesNotContain(UNPAID);
    }


    /** 첫 결제가 만료되고 다시 보낼 시간도 지나 새로 고르기를 기다린다. */
    private void submittedAndChoosingAgain() {
        approvedOnTab();
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        clock.advance(Duration.ofMinutes(31));
        empty(expired());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REAPPROVING);
    }


    /** 내역을 다시 읽으라고 하면 주문이 없다고 확인한 뒤 결제한다. */
    private void paidWithNewChoice() {
        approvesAgain();
        if (!pay()) {
            assertThat(checked(true, List.of())).contains("이 주문이 없다");
            assertThat(pay()).as(refusal).isTrue();
        }
        clock.advance(Duration.ofMinutes(1));
    }


    private void foundAmong(int picked, PaymentHandoffs.Line... lines) {
        judged(picked);
        paymentHandoffs.report(user.id(), caller.id(), flow().lookup().lookupId(), PaymentReports.handed(true, List.of(lines), true, true));
        assertThat(flow().phase()).isEqualTo(PaymentPhase.DONE);
    }


    private void judged(int picked) {
        judgeRuns.answer("{\"verdict\": \"FOUND\", \"matchedLine\": " + picked + ", \"matchedOrder\": " + picked + ", \"reason\": \"테스트 판정\"}");
    }


    private void submittedAgain() {
        approvedOnTab();
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        clock.advance(Duration.ofMinutes(2));
        empty(expired());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REOPENING);
        clock.advance(Duration.ofMinutes(1));
        assertThat(click(order("컵", 0, 18900, true), true)).as(refusal).isTrue();
        clock.advance(Duration.ofMinutes(1));
        expired();
    }


    private static PaymentHandoffs.Line at(Instant orderedAt) {
        return line(orderedAt, "ORDERS", "one");
    }


    private static PaymentHandoffs.Line line(Instant orderedAt, String source, String key) {
        return new PaymentHandoffs.Line("컵", 18900L, 1, orderedAt, null, source, "CONFIRMED", key, List.of(), "ORDER_TOTAL");
    }
}
