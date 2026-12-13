package com.bifos.assistant.followup.application.dto;

/**
 * 결제 할 일 한 줄이다.
 *
 * @param id 할 일 번호
 * @param paymentActionId 결제 묶음 첫 줄 번호
 * @param open 아직 열려 있는가
 */
public record PaymentTodo(Long id, Long paymentActionId, boolean open) {
}
