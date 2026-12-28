package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.mcp.payment.application.port.SentPayments;
import com.bifos.assistant.mcp.payment.application.port.SentPayments.SentPayment;
import com.bifos.assistant.mcp.payment.application.port.SentPayments.State;
import com.bifos.assistant.testsupport.OwnCasesOnly;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;

/** 결제를 보낸 화면의 기억이 결제 묶음의 상태를 따르는지 본다. 준비 코드는 {@link ChoiceSubmissionTest} 의 것을 쓴다. */
@ExtendWith(OwnCasesOnly.class)
class SentPaymentRecordsTest extends ChoiceSubmissionTest {
    @Autowired
    private SentPayments sentPayments;


    @Test
    @DisplayName("보낸 결제의 화면을 적어도 묶음의 상태와 시간 제한은 그대로이고, 결과 모름으로 닫혀도 기억이 남으며, 판단으로 푼 주소만 빠진다")
    void keepsScreensUntilReleased() {
        choose(0);
        assertThat(click(order("컵", 0, 18900, true), false)).isTrue();
        assertThat(sentPayments.of(caller)).as("적기 전").isEmpty();
        var before = actions.findPaymentRoots(user.id(), conversationId()).getFirst();

        remember("first");
        remember("second");

        assertThat(flow().phase()).isEqualTo(PaymentPhase.LOOKUP);
        assertThat(actions.findPaymentRoots(user.id(), conversationId()).getFirst().paymentWaitSince()).isEqualTo(before.paymentWaitSince());
        assertThat(only().state()).isEqualTo(State.AWAITING);
        assertThat(only().addresses()).containsExactlyInAnyOrder("first", "second");

        empty(flow().lookup().lookupId());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(only().state()).isEqualTo(State.CLOSED);
        sentPayments.forget(caller, "first");
        assertThat(only().addresses()).containsExactly("second");
    }


    @Test
    @DisplayName("내역에 주문이 없다고 확인하면 기억한 주소를 쓰지 않고, 다시 여는 중에 사람이 결제했다고 하면 다시 쓴다")
    void followsAbsentOrder() {
        choose(0);
        click(order("컵", 0, 18900, true), true);
        remember("first");

        empty(expired());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REOPENING);
        assertThat(only().state()).isEqualTo(State.UNPAID);
        assertThat(only().addresses()).isEmpty();

        flows.finished(handoff(), true);
        assertThat(only().state()).isEqualTo(State.AWAITING);
        assertThat(only().addresses()).containsExactly("first");
    }


    @Test
    @DisplayName("브리핑처럼 대화도 하위 작업도 없는 실행이 물으면 예외 없이 다른 일의 결제라고 답한다")
    void answersRunWithoutConversation() {
        choose(0);
        assertThat(click(order("컵", 0, 18900, true), false)).isTrue();
        remember("first");
        var briefing = mock(AgentExecution.class);
        when(briefing.userId()).thenReturn(user.id());
        // 대역은 Long 에 0 을 돌려주므로 빈 칸을 직접 정한다
        when(briefing.subtaskId()).thenReturn(null);
        when(briefing.conversationId()).thenReturn(null);

        assertThat(sentPayments.of(briefing)).singleElement().extracting(SentPayment::state).isEqualTo(State.OTHER);
    }


    private void remember(String address) {
        sentPayments.remember(caller, actions.findPaymentRoots(user.id(), conversationId()).getFirst().id(), "B1", address);
    }


    private SentPayment only() {
        var sent = sentPayments.of(caller);
        assertThat(sent).hasSize(1);
        return sent.getFirst();
    }
}
