package com.bifos.assistant.browser.application.dto;

/**
 * 브라우저 차례를 청한 답이다.
 *
 * @param granted 지금 브라우저를 써도 된다
 * @param ahead 앞에 선 수. 차례를 쥔 쪽을 센다. 차례는 받았지만 다른 로그인 탭이 브라우저를 잠가 기다리면 0 이다
 */
public record BrowserTurnAnswer(boolean granted, int ahead) {

    public static final BrowserTurnAnswer GRANTED = new BrowserTurnAnswer(true, 0);
}
