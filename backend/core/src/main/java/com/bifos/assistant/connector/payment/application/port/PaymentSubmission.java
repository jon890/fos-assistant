package com.bifos.assistant.connector.payment.application.port;

/** 인증 만료 뒤 내역 대조를 거친 재제출만 맡는다. */
public interface PaymentSubmission {

    /**
     * 다른 구매가 제출 중이면 끝난 뒤 처음부터 다시 한다. 주문서를 다시 준비해 증거를 새로 읽고, 승인값과 같을 때만 봉인한 뒤 결제 단추를 한 번 누른다. 트랜잭션 밖에서 부른다.
     *
     * @param rootId 결제 묶음 첫 줄 id
     * @param approvalActionId 다시 누를 승인 줄 id. 묶음의 지금 시도와 같아야 한다
     */
    void submit(Long rootId, Long approvalActionId);
}
