package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskStopResult;
import com.bifos.assistant.testsupport.OwnCasesOnly;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 마지막 선택으로 보낸 결제를 확정하지 못하고 끝낼 때 사용자와 비서에게 주는 글을 본다. 준비 코드는 {@link ChoiceSubmissionTest} 의 것을 쓴다. */
@ExtendWith(OwnCasesOnly.class)
class PaymentCloseNoticeTest extends ChoiceSubmissionTest {

    @ParameterizedTest(name = "멈춘 쪽={0}")
    @ValueSource(strings = {"비서", "사용자"})
    @DisplayName("주문이 없음을 확인한 뒤 일을 멈췄으면, 함께 닫힌 인증 카드는 사람이 받은 화면으로 세지 않고 주문이 없었다고 알린다")
    void stoppingDoesNotCountPaymentCard(String by) {
        askedWhileReopening();
        Long card = handoff().id();
        assertThat(by.equals("비서") ? scheduler.stopInConversation(user.id(), conversationId(), subtaskId).orElseThrow()
            : scheduler.stopSubtask(user.id(), conversationId(), subtaskId, subtaskId)).isEqualTo(SubtaskStopResult.STOPPED);
        assertThat(actions.findById(card).orElseThrow().handoff().outcome()).as("함께 닫힌 인증 카드").isEqualTo(HandoffOutcome.STOPPED);
        clock.advance(Duration.ofMinutes(12));

        limits.closeOverdue(clock.instant());

        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(notPaidAgainNotices()).as("결제되지 않은 것을 확인했다").isEqualTo(1);
        assertThat(unknownNotices()).isZero();
    }


    @ParameterizedTest(name = "사람이 받은 화면={0}")
    @ValueSource(strings = {"돌려준 화면", "함께 닫힌 로그인 카드", "다시 연 인증 카드"})
    @DisplayName("주문이 없음을 확인한 뒤 사람이 화면을 받았으면, 일을 그만둬 카드가 함께 닫혀도 주문이 없었다고 하지 않고 확인하지 못했다고 알린다")
    void stoppingKeepsHandedScreensCounted(String screen) {
        askedWhileReopening();
        switch (screen) {
            case "돌려준 화면" -> otherScreenReturned();
            case "함께 닫힌 로그인 카드" -> screenApprovals.handOffScreen(user, caller.id(), "other", HandoffNeed.LOGIN, "로그인해 주세요", null, true);
            default -> {
                openScreen(handoff().publicId());
                clock.advance(Duration.ofMinutes(1));
                closeScreen();
            }
        }
        clock.advance(Duration.ofMinutes(1));
        assertThat(scheduler.stopSubtask(user.id(), conversationId(), subtaskId, subtaskId)).isEqualTo(SubtaskStopResult.STOPPED);
        assertThat(actions.findAll().stream().filter(row -> row.handoff() != null && row.handoff().closedAt() == null)).as("열려 있는 카드").isEmpty();
        clock.advance(Duration.ofMinutes(12));

        limits.closeOverdue(clock.instant());

        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(unknownNotices()).isEqualTo(1);
        assertThat(notPaidAgainNotices()).isZero();
    }


    @Test
    @DisplayName("결제 전 확인에서 같은 때의 똑같은 주문이 둘이면, 판정이 한 건을 골라도 승인을 거두고 판정의 글 대신 중복 결제인지 확인해 달라고 알리게 한다")
    void checkBeforePayingReportsTwinOrders() {
        approvedOnTab();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        assertThat(pay()).as("내역을 확인하기 전").isFalse();
        judgedFirstLine();

        assertThat(checked(true, twins())).contains("앞선 승인을 거뒀다", "중복 결제가 아닌지").doesNotContain("한 건이 맞다");

        assertThat(pay()).as("거둔 승인").isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("다시 결제하려다 로그인 카드를 마친 뒤 읽은 내역에 똑같은 주문이 둘이면, 다시 결제하지 않고 닫을 때 주문이 없었다고 하지 않는다")
    void twinOrdersStopPayingAgain() {
        loginCardDone(loginCardViewedWhileReopening());
        judgedFirstLine();

        assertThat(checked(true, twins())).contains("중복 결제가 아닌지").doesNotContain("한 건이 맞다");

        assertThat(pay()).isFalse();
        assertThat(clicks).as("처음 한 번").hasValue(1);
        clock.advance(Duration.ofMinutes(12));
        limits.closeOverdue(clock.instant());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(unknownNotices()).isEqualTo(1);
        assertThat(notPaidAgainNotices()).isZero();
    }


    private void judgedFirstLine() {
        judgeRuns.answer("{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": 1, \"reason\": \"한 건이 맞다\"}");
    }


    private List<PaymentHandoffs.Line> twins() {
        return Stream.of("one", "two").map(key -> new PaymentHandoffs.Line("컵", 18900L, 1, clock.instant(), null, "ORDERS", "CONFIRMED", key, List.of(), "ORDER_TOTAL"))
            .toList();
    }
}
