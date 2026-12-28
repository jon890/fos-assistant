package com.bifos.assistant.followup.application.dto;

/**
 * 사람이 할 일을 끝냈거나 하지 않기로 닫았다는 사건이다. 커밋 뒤에 받는다. 결제 할 일이면 {@code connector.payment} 가 받아 결제 묶음과 맡긴 일 카드를 닫는다
 * (docs/features/connectors/payment-handoff/design.md 의 「다시 알림 시계와 할 일로 내리기(REQ7, REQ8, PR2)」).
 *
 * @param followUpId 할 일 번호
 * @param userId 할 일 주인
 * @param paymentActionId 결제 할 일이면 그 결제 묶음 첫 줄 번호. 그 밖의 할 일은 null
 * @param done 끝났으면 참, 하지 않기로 닫았으면 거짓
 */
public record FollowUpClosed(Long followUpId, Long userId, Long paymentActionId, boolean done) {
}
