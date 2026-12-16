package com.bifos.assistant.mcp.browser.application.dto;

/** 결제 화면을 사람에게 넘길 때 구매 허락을 확인한 결과다. */
public enum PaymentHandoffAccess {
    ALLOWED,
    PURCHASE_NOT_GRANTED,
    SCREEN_CHANGED
}
