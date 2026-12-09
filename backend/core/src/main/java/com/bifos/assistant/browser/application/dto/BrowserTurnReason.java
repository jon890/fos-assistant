package com.bifos.assistant.browser.application.dto;

/**
 * 브라우저 차례를 청한 답의 사유다(docs/features/browser/browser-lock/design.md 의 「차례 줄의 바뀜」 의 답의 사유).
 */
public enum BrowserTurnReason {
    /** 차례를 받았다 */
    GRANTED,
    /** 다른 비서 일이나 승인한 실행이 브라우저를 쓴다. 앞에 선 수를 함께 준다 */
    OTHER,
    /** 사람이 브라우저를 쥐었다. 돌려주면 차례가 온다 */
    HUMAN,
    /** 다른 일이 카드 확인을 기다리는 동안 화면을 붙잡았다 */
    HELD,
    /** 사람이 이 일에게서 브라우저를 가져갔다. 이 일은 지금 단계에서 짧게 끝낸다 */
    TAKEN,
    /** 이 일이 띄운 넘기기 카드가 사람 차지를 만든다. 브라우저를 다시 부르지 않고 짧게 끝낸다 */
    HANDED,
    /** 너무 오래 기다려 포기했다 */
    GAVE_UP
}
