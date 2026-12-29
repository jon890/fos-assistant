package com.bifos.assistant.chat.turn.application.port;

import com.bifos.assistant.chat.turn.application.dto.TurnIntent;

/**
 * 서버가 이 대화에 물었고 사용자의 답을 기다리는 결제 질문의 구역을 내는 port 다(docs/features/connectors/payment-handoff/design.md 의 "내역의 주문이 이번
 * 결제인지 묻기"). {@code chat} 은 결제 묶음을 모른다. {@code connector.payment} 가 구현한다.
 */
public interface PaymentQuestionSection {

    /** @return turn 입력 앞에 둘 구역 글. 빈 줄로 끝난다. 기다리는 질문이 없거나 사용자가 보낸 글이 아니거나 읽지 못했으면 빈 글 */
    String section(Long userId, Long conversationId, TurnIntent intent);
}
