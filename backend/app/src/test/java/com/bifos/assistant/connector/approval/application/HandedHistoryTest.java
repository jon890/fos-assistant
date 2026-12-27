package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.testsupport.OwnCasesOnly;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 주문서를 돌려받은 구매에서 읽은 내역마다 비서에게 무엇을 하라고 하는지 본다. 준비 코드는 {@link ChoiceSubmissionTest} 의 것을 쓴다. */
@ExtendWith(OwnCasesOnly.class)
class HandedHistoryTest extends ChoiceSubmissionTest {

    @Test
    @DisplayName("주문 내역을 읽지 못하고 이번 주문과 무관한 결제만 보였으면 새 카드를 열지 않고 다시 읽게 하며, 다시 읽어 주문이 없는 것을 확인하면 새 카드를 연다")
    void unrelatedLineIsReadAgain() {
        startsCheck();

        assertThat(checked(false, List.of(payment("영화 관람권", 9000L)))).contains("다시 열어 읽고");
        assertThat(candidates.receive(caller, cupListing())).as("아직 확인하지 못함").contains("lookupId=").doesNotContain("를 표시했다");

        assertThat(checked(true, List.of())).contains("이 주문이 없다");
        assertThat(candidates.receive(caller, cupListing())).contains("를 표시했다");
        assertThat(clicks).hasValue(0);
    }


    @ParameterizedTest(name = "상품={0}, 금액={1}")
    @CsvSource({"컵, 9000", "영화 관람권, 19400", "영화 관람권,"})
    @DisplayName("주문 내역을 읽지 못했고 이번 주문일 수 있는 결제가 보였으면, 다시 읽어 주문이 없다고 보고해도 새 카드를 열지 않는다")
    void possibleLineStaysUndecided(String product, Long amount) {
        startsCheck();

        assertThat(checked(false, List.of(payment(product, amount)))).contains("새 카드를 열지 않는다").doesNotContain("다시 열어 읽고");

        checked(true, List.of());
        assertThat(candidates.receive(caller, cupListing())).contains("새 카드를 열지 않는다").doesNotContain("를 표시했다", "lookupId=");
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("같은 승인으로 다시 준비하던 구매는 새 카드를 열 수 없으므로, 주문이 없는 것을 확인해도 새 카드를 열라고 하지 않고 새로 부탁해 달라고 알리게 한다")
    void approvalBeingPreparedAgainIsNotToldToOpenNewCard() {
        approvedOnTab();
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        empty(expired());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REOPENING);
        clock.advance(Duration.ofMinutes(1));
        otherScreenReturned();
        assertThat(pay()).as("내역을 확인하기 전").isFalse();
        conversationSheetReturned();

        assertThat(checked(true, List.of())).contains("이 주문이 없다", "새로 부탁해 달라고").doesNotContain("purchase_candidates", "ask_user");

        assertThat(candidates.receive(caller, cupListing())).doesNotContain("를 표시했다");
        assertThat(clicks).as("처음 보낸 결제 한 번").hasValue(1);
    }


    /** 주문서를 돌려받고 결제하지 않았다고 답한 구매의 내역 확인을 시작한다. */
    private void startsCheck() {
        acceptedAfterSheetReturned();
        answered(clock.instant());
        noneJudged();
        refusal = submissions.checkOrders(caller, null);
    }


    /** 결제 내역에서 읽은 줄이다. */
    private PaymentHandoffs.Line payment(String product, Long amount) {
        return new PaymentHandoffs.Line(product, amount, 1, clock.instant(), null, "PAYMENTS", "CONFIRMED", "one", List.of(), "CHARGE");
    }
}
