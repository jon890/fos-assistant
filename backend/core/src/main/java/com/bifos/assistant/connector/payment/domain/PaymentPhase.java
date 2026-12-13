package com.bifos.assistant.connector.payment.domain;

import java.util.Set;

/** 결제 묶음의 상태다. 전이는 docs/features/connectors/payment-handoff/design.md 의 「상태 전이」 가 갖는다. */
public enum PaymentPhase {
    HANDED,
    CHECKING,
    WRAPPING,
    LOOKUP,
    RESUBMITTING,
    REOPENING,
    REAPPROVING,
    DEFERRED,
    DONE,
    UNKNOWN,
    TODO_DONE,
    STOPPED;


    private static final Set<PaymentPhase> WAITING = Set.of(CHECKING, WRAPPING, LOOKUP, RESUBMITTING, REOPENING, REAPPROVING);
    private static final Set<PaymentPhase> ENDED = Set.of(DONE, UNKNOWN, TODO_DONE, STOPPED);


    /** 서버나 비서, 새 승인 카드를 기다리는 상태인가. 이 상태에서만 기다림 시각을 적는다. */
    public boolean waiting() {
        return WAITING.contains(this);
    }


    public boolean ended() {
        return ENDED.contains(this);
    }
}
