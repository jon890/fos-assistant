package com.bifos.assistant.browser.application.dto;

/**
 * 브라우저 차례를 청한 답의 사유다(docs/features/browser/browser-lock/design.md 의 「차례 줄의 바뀜」 의 답의 사유).
 */
public enum BrowserTurnReason {
    /** 차례를 받았다 */
    GRANTED,
    /** 다른 비서 일이나 승인한 실행이 브라우저를 쓴다. 앞에 선 수를 함께 준다 */
    OTHER,
    /** 켜진 브라우저가 많거나 메모리가 모자라 이 자리의 브라우저를 켤 수 없다. 자리가 나면 서버가 켜고 차례를 준다 */
    FULL,
    /** 사람이 다른 카드로 브라우저를 넘겨받았다. 그 카드를 마치면 차례가 온다 */
    HUMAN,
    /** 다른 일이 카드 확인을 기다리는 동안 화면을 붙잡았다 */
    HELD,
    /** 이 일이 띄운 넘기기 카드가 사람 차지를 만든다. 브라우저를 다시 부르지 않고 짧게 끝낸다 */
    HANDED,
    /** 같은 대화의 앞 답이 띄운 카드로 사람이 쓴다. 짧게 끝내지만, 카드를 마쳐도 이 부탁이 이어진다는 보장은 없다 */
    EARLIER_CARD,
    /** 너무 오래 기다려 포기했다 */
    GAVE_UP
}
