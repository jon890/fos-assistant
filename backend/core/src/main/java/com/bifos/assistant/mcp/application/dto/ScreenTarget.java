package com.bifos.assistant.mcp.application.dto;

import java.util.Map;

/**
 * 사람에게 넘길 탭이나 넘기지 않는 까닭이다.
 *
 * @param tab 넘길 탭. 넘기지 않으면 null
 * @param refusal 넘기지 않는 까닭. 넘기거나 {@code stopped} 가 있으면 null
 * @param stopped 넘기기 전에 이미 멈춘 도구 결과. 있으면 그대로 비서에게 준다. 없으면 null
 */
public record ScreenTarget(String tab, Refusal refusal, Map<String, Object> stopped) {

    public ScreenTarget(String tab, Refusal refusal) {
        this(tab, refusal, null);
    }


    /** 넘기지 않는 까닭이다. */
    public enum Refusal {
        /** 지금 화면이 없거나, 요청한 탭이 지금 화면이 아니거나, 지금 화면을 읽어 확인하지 못했다 */
        NO_TAB,
        /** 결제 넘기기가 열려 있다 */
        PAYMENT_HELD,
        /** 지금 화면이 주문서다 */
        PAYMENT_SCREEN,
        /** 승인한 제출이 연 결제 창이다. 본인 정보 도구로 마치거나 그 도구로 넘긴다 */
        PAYMENT_WINDOW,
        /** 결제를 보내고 결과를 기다리는데 결제 창이 아닌 결제 화면이다. 주문 내역으로 결과를 확인한다 */
        PAYMENT_CHECKING,
        /** 결제를 보낸 주문서가 그대로 보인다. 끼워진 결제 창이 떠 있는지 비서가 먼저 본다 */
        PAYMENT_SHEET,
        /** 그 실행의 구매 상태로 본 결제 인증 화면이다. 결제 넘기기의 인증 단계로 넘긴다 */
        PAYMENT_AUTH,
        /** 확인 창이 떠 있어 읽지 못하는데 그 실행의 구매나 결제와 이어진 화면이다 */
        PAYMENT_DIALOG,
        /** 결제를 보낸 뒤 확인 창에 막혔는데 이 결제의 화면인지 알 수 없다. 사람이 창에 답하면 새 결제가 될 수 있다 */
        PAYMENT_DIALOG_UNSURE,
        /** 다른 일이 브라우저 차례를 쥐었다 */
        OTHER_TURN
    }


    public static ScreenTarget refused(Refusal refusal) {
        return new ScreenTarget(null, refusal);
    }
}
