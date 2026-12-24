package com.bifos.assistant.browser.application.dto;

/**
 * 브라우저를 청한 답이다.
 *
 * @param granted 지금 브라우저를 써도 된다
 * @param ahead 자리를 기다리는 줄에서 앞에 선 일의 수. 자리를 받은 일이면 0 이다
 * @param reason 답의 사유
 */
public record BrowserTurnAnswer(boolean granted, int ahead, BrowserTurnReason reason) {

    public static final BrowserTurnAnswer GRANTED = new BrowserTurnAnswer(true, 0, BrowserTurnReason.GRANTED);


    public static BrowserTurnAnswer refused(BrowserTurnReason reason, int ahead) {
        return new BrowserTurnAnswer(false, ahead, reason);
    }
}
