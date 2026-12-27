package com.bifos.assistant.connector.handoff.application.port;

/**
 * 결제 할 일의 "지금 하기" 로 이어 간 결제를 다시 할 일로 돌리는 포트다. 구현은 {@code connector.payment} 다(docs/features/connectors/payment-handoff/design.md
 * 의 「실패와 일관성」).
 */
public interface ResumedPayments {

    /**
     * 그 하위 작업의 실행이 실패해 이어 가던 결제를 할 일로 돌리고, 까닭과 다시 하는 방법을 대화에 남긴다. 사람이 확인이나 고르기를 하는 중인 결제는 두고, 할 일이 이미 닫혔으면
     * 돌리지 않는다. 사용자 행을 잠근 트랜잭션에서 부른다.
     *
     * @param errorCode 실패한 실행의 오류 코드. 실행을 시작하지 못했으면 null 이다
     * @return 할 일로 돌린 결제가 있다
     */
    boolean returnToTodo(Long userId, Long subtaskId, String errorCode);


    /** 그 하위 작업에 "지금 하기" 로 이어 가 비서의 일을 기다리는 결제가 있는가. 할 일이 이미 닫혔으면 세지 않는다. */
    boolean resuming(Long subtaskId);
}
