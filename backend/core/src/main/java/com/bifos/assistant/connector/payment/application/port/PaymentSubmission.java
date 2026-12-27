package com.bifos.assistant.connector.payment.application.port;

import com.bifos.assistant.connector.payment.application.dto.ConfirmPress;

/**
 * 결제 묶음이 사람의 승인으로 결제 단추를 누르는 두 경계다(docs/features/connectors/payment-handoff/design.md 의 「두 경계」). 이름과 인자는 쇼핑 주문 설계와
 * 맞춘 것이라 바꾸지 않는다. 누르기 직전의 승인값 대조와 한 번만 쓰는 claim 은 구현이 지킨다.
 */
public interface PaymentSubmission {

    /**
     * 다른 구매가 제출 중이면 끝난 뒤 처음부터 다시 한다. 주문서를 다시 준비해 증거를 새로 읽고, 승인값과 같을 때만 봉인한 뒤 결제 단추를 한 번 누른다. 트랜잭션 밖에서 부른다.
     *
     * @param rootId 결제 묶음 첫 줄 id
     * @param approvalActionId 다시 누를 승인 줄 id. 묶음의 지금 시도와 같아야 한다
     */
    void submit(Long rootId, Long approvalActionId);


    /**
     * 인증 뒤 남은 확정 단추를 한 번 누른다. 트랜잭션 밖에서 부른다.
     *
     * @param target 화면 판단이 고른 확정 단추 요소 번호
     * @return 누른 결과. {@link ConfirmPress#BUSY} 면 아무것도 누르거나 적지 않았다
     */
    ConfirmPress confirm(Long rootId, Long approvalActionId, String target);


    /** 결제의 결과가 정해졌다. 확정 단추를 누른 승인 줄이면 브라우저가 누른 뒤에 이어 가던 요청 확인을 끝낸다. 커밋한 뒤 부르고, 브라우저의 답을 기다리지 않는다. */
    void ended(Long rootId, Long approvalActionId);
}
