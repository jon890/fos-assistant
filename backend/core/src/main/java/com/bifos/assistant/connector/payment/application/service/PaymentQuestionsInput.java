package com.bifos.assistant.connector.payment.application.service;

import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.chat.turn.application.port.PaymentQuestionSection;
import com.bifos.assistant.connector.payment.application.PaymentFlows;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 답을 기다리는 결제 질문이 있는 동안 사용자가 보낸 글의 입력 앞에 그 질문을 넣는다(docs/features/connectors/payment-handoff/design.md 의 "내역의 주문이
 * 이번 결제인지 묻기").
 *
 * <p>질문은 알림 줄로만 남고({@link ConversationNotices}), 맡긴 일의 결제면 비서는 물은 사실도 모른다. 사용자의 글이 답인지와 그 뜻은 비서가 정한다. 자동으로 연 turn 의
 * 답은 서버가 받지 않으므로 넣지 않는다. 읽기에 실패하면 구역을 빼고 경고 로그만 남긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class PaymentQuestionsInput implements PaymentQuestionSection {

    static final String HEADER = """
            # 답을 기다리는 결제 질문

            서버가 이 대화에서 사용자에게 주문 내역의 아래 주문이 방금 결제한 것인지 물었고 아직 답을 받지 못했다.""";
    static final String GUIDE = """
            사용자의 이번 글이 그 답이면 다른 일보다 먼저 payment_orders_report(mcp__fos_assistant__payment_orders_report)의 userAnswer 로 알린다. \
            물었던 주문을 방금 결제했다고 확인하면 SAME_PAYMENT, 물었던 주문이 모두 다른 주문이라고 하면 OTHER_ORDER 다. readable 은 true, orders 는 빈 배열로 둔다. \
            어느 주문인지 밝히지 않고 결제했다고만 하면 어느 주문인지 되묻고 userAnswer 를 보내지 않는다. \
            맡긴 일의 준비 상태를 조회해서 사용자 답을 대신하지 않는다. 답이 아니면 넣지 않고 사용자의 글에 답한다.""";

    /** 결제 묶음은 이어 가기로 turn 을 열어, 바로 주입하면 Bean 이 서로를 기다린다. */
    private final ObjectProvider<PaymentFlows> flows;


    @Override
    public String section(Long userId, Long conversationId, TurnIntent intent) {
        if (!(intent instanceof TurnIntent.Fresh || intent instanceof TurnIntent.RetryQuestion)) {
            return "";
        }
        List<String> waiting;
        try {
            waiting = flows.getObject().waitingQuestions(userId, conversationId);
        } catch (RuntimeException ex) {
            log.warn("payment questions skipped conversationId={} reason={}", conversationId, ex.getClass().getSimpleName());
            return "";
        }
        if (waiting.isEmpty()) {
            return "";
        }
        return HEADER + "\n- " + String.join("\n- ", waiting) + "\n" + GUIDE + "\n\n";
    }
}
