package com.bifos.assistant.connector.payment.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.payment.application.PaymentFlows;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.mcp.payment.application.McpPaymentTools;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 답을 기다리는 결제 질문을 사용자가 보낸 글의 입력 앞에 넣는지 본다. */
class PaymentQuestionsInputTest {

    private static final TurnIntent FRESH = new TurnIntent.Fresh();

    private final PaymentFlows flows = mock(PaymentFlows.class);
    private final PaymentQuestionsInput input = new PaymentQuestionsInput(beans().getBeanProvider(PaymentFlows.class));


    private StaticListableBeanFactory beans() {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("flows", flows);
        return beans;
    }


    @Test
    @DisplayName("물은 주문에 관한 답만 보내고, 어떤 주문인지 모르면 되묻도록 안내한다")
    void prependsQuestionAndAnswerField() {
        when(flows.waitingQuestions(7L, 3L)).thenReturn(List.of("12월 27일 10:12에 들어간 18,900원 주문"));

        assertThat(input.section(7L, 3L, FRESH)).startsWith("# 답을 기다리는 결제 질문").endsWith("\n\n")
            .contains("- 12월 27일 10:12에 들어간 18,900원 주문\n", McpPaymentTools.REPORT, "userAnswer", McpPaymentTools.SAME_PAYMENT, McpPaymentTools.OTHER_ORDER,
                "물었던 주문을 방금 결제했다고 확인하면", "어느 주문인지 되묻고 userAnswer 를 보내지 않는다", "준비 상태를 조회해서 사용자 답을 대신하지 않는다");
    }


    @Test
    @DisplayName("기다리는 결제 질문이 없거나 읽지 못하면 아무 글도 내지 않는다")
    void leavesInputWithoutQuestion() {
        when(flows.waitingQuestions(7L, 3L)).thenReturn(List.of());
        assertThat(input.section(7L, 3L, FRESH)).isEmpty();

        when(flows.waitingQuestions(7L, 3L)).thenThrow(new IllegalStateException("down"));
        assertThat(input.section(7L, 3L, FRESH)).isEmpty();
    }


    @Test
    @DisplayName("사용자가 보낸 글이 아닌 자동 차례에는 답을 받을 수 없으므로 질문을 읽지도 넣지도 않는다")
    void skipsAutomaticTurn() {
        assertThat(input.section(7L, 3L, null)).isEmpty();
        verify(flows, never()).waitingQuestions(7L, 3L);
    }
}
