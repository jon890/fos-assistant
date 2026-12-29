package com.bifos.assistant.mcp.application.dto;

import java.util.Map;

/**
 * 사람에게 넘길 탭이나 넘기지 않는 까닭이다.
 *
 * @param tab 넘길 탭. 넘기지 않으면 null
 * @param refusal 넘기지 않는 까닭. 넘기거나 {@code stopped} 가 있으면 null
 * @param stopped 넘기기 전에 이미 멈춘 도구 결과. 있으면 그대로 비서에게 준다. 없으면 null
 * @param purchaseBlocked 이 화면의 구매 단추를 확인하다 막았는가. 진행할 수 없다는 까닭으로는 넘기지 않는다
 * @param unread 이번에 화면을 읽지 못한 채 넘기는가. 어떤 화면인지 서버가 모르므로 비서가 적은 종류로 카드를 남기지 않는다
 */
public record ScreenTarget(String tab, Refusal refusal, Map<String, Object> stopped, boolean purchaseBlocked, boolean unread) {

    public ScreenTarget(String tab, Refusal refusal) {
        this(tab, refusal, null);
    }


    public ScreenTarget(String tab, Refusal refusal, Map<String, Object> stopped) {
        this(tab, refusal, stopped, false, false);
    }


    /** 넘기지 않는 까닭이다. */
    public enum Refusal {
        /** 지금 화면이 없거나, 요청한 탭이 지금 화면이 아니거나, 지금 화면을 읽어 확인하지 못했다 */
        NO_TAB,
        /** 결제 넘기기가 열려 있다 */
        PAYMENT_HELD,
        /** 지금 화면이 주문서다 */
        PAYMENT_SCREEN,
        /** 보낸 결제의 결과를 기다리는 동안 비서가 본인 인증 화면이라고 했다. 결제 넘기기의 인증 단계로 넘긴다 */
        PAYMENT_AUTH,
        /** 다른 일이 브라우저 차례를 쥐었다 */
        OTHER_TURN
    }


    public static ScreenTarget refused(Refusal refusal) {
        return new ScreenTarget(null, refusal);
    }


    /** 화면을 읽지 못한 채 넘길 탭이다. */
    public static ScreenTarget unread(String tab) {
        return new ScreenTarget(tab, null, null, false, true);
    }
}
