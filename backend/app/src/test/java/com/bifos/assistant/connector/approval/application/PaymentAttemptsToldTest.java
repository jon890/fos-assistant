package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.testsupport.OwnCasesOnly;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/** 완료로 확인한 결제를 전하는 비서에게 제출 횟수와 앞 시도의 결과를 바르게 주는지 본다. 준비 코드는 {@link ChoiceSubmissionTest} 의 것을 쓴다. */
@ExtendWith(OwnCasesOnly.class)
class PaymentAttemptsToldTest extends ChoiceSubmissionTest {

    private static final String TWICE = "결제를 2번 제출했다";
    private static final String UNPAID = "앞 시도는 결제되지 않은 것을 내역에서 확인하고 다시 제출했다";
    private static final String UNKNOWN = "앞 시도의 결과는 확인하지 못했다";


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

        assertThat(paymentFact()).contains(TWICE, UNKNOWN, "중복 결제가 없는지").doesNotContain(UNPAID);
    }


    @Test
    @DisplayName("두 번 제출한 뒤 찾은 주문의 시각이 내역에 보이지 않으면, 앞 시도의 결과를 확인하지 못했다고 적는다")
    void orderWithoutTimeLeavesAttemptsUnknown() {
        submittedAgain();
        foundOrder(at(null));

        assertThat(paymentFact()).contains(TWICE, UNKNOWN).doesNotContain(UNPAID);
    }


    @Test
    @DisplayName("앞 시도의 주문일 수 있는 줄이 나와 승인을 거둔 뒤 새로 골라 제출했으면, 완료로 확인해도 앞 시도의 결과를 확인하지 못했다고 적는다")
    void withdrawnApprovalLeavesAttemptUnknown() {
        loginCardDone(loginCardViewedWhileReopening());
        judgeRuns.answer("{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": 1, \"reason\": \"테스트 판정\"}");
        assertThat(checked(true, Stream.of("one", "two").map(key -> new PaymentHandoffs.Line("컵", 18900L, 1, clock.instant(), null, "ORDERS", "CONFIRMED", key, List.of(),
            "ORDER_TOTAL")).toList())).contains("앞선 승인을 거뒀다");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REAPPROVING);
        clock.advance(Duration.ofMinutes(1));
        approvesAgain();
        if (!pay()) {
            assertThat(checked(true, List.of())).contains("이 주문이 없다");
            assertThat(pay()).as(refusal).isTrue();
        }
        foundOrder(seen("컵", 18900L));

        assertThat(paymentFact()).contains(TWICE, UNKNOWN).doesNotContain(UNPAID);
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
        return new PaymentHandoffs.Line("컵", 18900L, 1, orderedAt, null, "ORDERS", "CONFIRMED", "one", List.of(), "ORDER_TOTAL");
    }
}
