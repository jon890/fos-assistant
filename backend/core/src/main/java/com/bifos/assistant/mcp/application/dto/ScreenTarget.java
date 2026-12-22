package com.bifos.assistant.mcp.application.dto;

/**
 * 사람에게 넘길 탭이나 넘기지 않는 까닭이다.
 *
 * @param tab 넘길 탭. 넘기지 않으면 null
 * @param refusal 넘기지 않는 까닭. 넘기면 null
 */
public record ScreenTarget(String tab, Refusal refusal) {

    /** 넘기지 않는 까닭이다. */
    public enum Refusal {
        /** 지금 화면이 없거나, 요청한 탭이 지금 화면이 아니거나, 지금 화면을 읽어 확인하지 못했다 */
        NO_TAB,
        /** 결제 넘기기가 열려 있다 */
        PAYMENT_HELD,
        /** 지금 화면이 주문서다 */
        PAYMENT_SCREEN,
        /** 그 실행의 구매 상태로 본 결제 인증 화면이다. 결제 넘기기의 인증 단계로 넘긴다 */
        PAYMENT_AUTH,
        /** 확인 창이 떠 있어 읽지 못하는데 그 실행의 구매나 결제와 이어진 화면이다 */
        PAYMENT_DIALOG,
        /** 다른 일이 브라우저 차례를 쥐었다 */
        OTHER_TURN
    }


    public static ScreenTarget refused(Refusal refusal) {
        return new ScreenTarget(null, refusal);
    }
}
