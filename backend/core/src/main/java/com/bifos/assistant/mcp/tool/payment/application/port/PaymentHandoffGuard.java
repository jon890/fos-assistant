package com.bifos.assistant.mcp.tool.payment.application.port;

/**
 * 결제를 사람에게 넘긴 동안 그 실행 트리의 화면 조작을 막는 포트다. 구현은 {@code connector.payment} 가 갖는다
 * (docs/features/connectors/payment-handoff/design.md 의 「본인 확인 화면의 클릭 막기(REQ4, 스펙 DECISION24)」). 탭은 보지 않는다. 인증 창이 새 탭으로 떠도 막는다.
 */
public interface PaymentHandoffGuard {

    /** 그 실행 트리가 연 결제 넘기기의 묶음이 사람을 기다리는 중이면 참이다. */
    boolean open(Long executionRootId);
}
