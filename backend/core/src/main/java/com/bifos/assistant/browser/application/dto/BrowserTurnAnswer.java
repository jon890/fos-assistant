package com.bifos.assistant.browser.application.dto;

/**
 * 브라우저 차례를 청한 답이다.
 *
 * @param granted 지금 브라우저를 써도 된다
 * @param ahead 앞에 선 수. 차례를 쥔 쪽을 센다. 사람이 쥐었거나 맡아 둔 자리의 답이면 0 이다
 * @param reason 답의 사유
 */
public record BrowserTurnAnswer(boolean granted, int ahead, BrowserTurnReason reason, Long conversationId) {


    public static final BrowserTurnAnswer GRANTED = new BrowserTurnAnswer(true, 0, BrowserTurnReason.GRANTED, null);

    /** 차례가 아닌 답이다. */
    public static BrowserTurnAnswer refused(BrowserTurnReason reason, int ahead) {
        return new BrowserTurnAnswer(false, ahead, reason, null);
    }
}
