package com.bifos.assistant.mcp.browser.application.dto;

/** 승인한 결제를 보낸 뒤 지금 화면에서 비서가 할 다음 일이다. 안내하는 쪽과 받아 주는 도구가 같은 값을 보아, 안내한 도구가 거절하지 않게 한다. */
public enum PaymentStep {
    /** 결과를 기다리는 결제가 없다 */
    NONE,
    /** 본인 정보 도구가 받아 주는 결제 창이다. 값을 넣거나 그 도구의 handoff 로 사람에게 넘긴다 */
    IDENTITY,
    /** 결제가 진행 중일 수 있는 그 밖의 화면이다. 값을 넣지 않고 결제 넘기기의 인증 단계(VERIFY)로 사람에게 넘긴다 */
    VERIFY,
    /** 제출한 주문서나 비서가 연 화면이거나, 결제 신호가 없는 주문한 사이트의 화면(주문 완료)이다. 주문 내역으로 결과를 확인한다 */
    ORDERS
}
