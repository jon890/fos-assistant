package com.bifos.assistant.mcp.tool.payment.application.dto;

/**
 * 확인 창에 답하는 도구의 인자다.
 *
 * @param message 비서가 읽은 창의 글
 * @param confirmsPayment 수락하면 결제나 주문이 확정된다고 비서가 본 창인가
 */
public record DialogAnswerCall(String message, boolean accept, boolean confirmsPayment) {
}
