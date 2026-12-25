package com.bifos.assistant.browser.application.dto;

/** 브라우저를 청한 답의 사유다(docs/features/browser/browser-per-subtask/design.md 의 「배정과 대기」). */
public enum BrowserTurnReason {

    /** 지금 쓴다 */
    GRANTED,
    /** 빈 자리가 없거나, 그 일이 낸 승인한 실행이 그 브라우저를 조작한다. 앞에 선 일의 수를 함께 준다 */
    OTHER,
    /** 이 일이 띄운 카드로 사람이 브라우저를 쓴다. 브라우저를 다시 부르지 않고 짧게 끝낸다 */
    HANDED,
    /** 너무 오래 기다려 포기했다 */
    GAVE_UP
}
