package com.bifos.assistant.mcp.application.dto;

import java.util.Map;

/**
 * 사람에게 넘길 탭이나 넘기지 않는 까닭이다.
 *
 * @param tab 넘길 탭. 넘기지 않으면 null
 * @param refusal 넘기지 않는 까닭. 넘기거나 {@code stopped} 가 있으면 null
 * @param stopped 넘기기 전에 이미 멈춘 도구 결과. 있으면 그대로 비서에게 준다. 없으면 null
 * @param purchaseBlocked 이 화면의 구매 단추를 확인하다 막았는가. 진행할 수 없다는 까닭으로는 넘기지 않는다
 * @param userSpoke 구매 단추를 막은 뒤 사용자가 그 대화에 글을 보냈는가. 막은 화면이 아니면 거짓이다. 막은 화면을 사용자가 넘기라고 했다는 까닭으로는 참일 때만 넘긴다
 */
public record ScreenTarget(String tab, Refusal refusal, Map<String, Object> stopped, boolean purchaseBlocked, boolean userSpoke) {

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
        /** 그 실행의 구매 상태로 본 결제 인증 화면이다. 결제 넘기기의 인증 단계로 넘긴다 */
        PAYMENT_AUTH,
        /** 다른 일이 브라우저 차례를 쥐었다 */
        OTHER_TURN
    }


    public static ScreenTarget refused(Refusal refusal) {
        return new ScreenTarget(null, refusal);
    }
}
