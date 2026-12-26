package com.bifos.assistant.connector.payment.application.dto;

import com.bifos.assistant.browser.lock.application.dto.BrowserTurnHold;

/** 결제 화면을 판단하는 동안 붙잡은 브라우저 차례 자리와 그 주인이다. */
public record PaymentJudgeSeat(Long userId, BrowserTurnHold hold) {
}
