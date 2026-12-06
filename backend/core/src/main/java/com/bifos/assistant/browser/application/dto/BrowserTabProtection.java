package com.bifos.assistant.browser.application.dto;

/** 승인이나 넘기기가 지키는 탭의 접근 판정이다. */
public enum BrowserTabProtection {
    FREE,
    /** 사람에게 넘겨졌거나 다른 작업이 이어 갈 탭이다. */
    KEPT,
    /** 이 대화와 하위 작업에 구매를 이어 가도록 넘긴 탭이다. 닫기는 계속 막는다. */
    PURCHASE
}
