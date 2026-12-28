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
    PAYMENT_CONFIRMED,
    UNKNOWN,
    TODO_DONE,
    /** 사용자가 결제 할 일을 하지 않기로 닫았다. 결제했는지는 모른다. */
    TODO_CLOSED,
    NOT_SENT,
    STOPPED;


    private static final Set<PaymentPhase> WAITING = Set.of(CHECKING, WRAPPING, LOOKUP, RESUBMITTING, REOPENING, REAPPROVING);
    private static final Set<PaymentPhase> ENDED = Set.of(DONE, PAYMENT_CONFIRMED, UNKNOWN, TODO_DONE, TODO_CLOSED, NOT_SENT, STOPPED);


    /** 서버나 비서, 새 승인 카드를 기다리는 상태인가. 기다림 시각을 적는 상태는 이것보다 넓다({@link #timed()}). */
    public boolean waiting() {
        return WAITING.contains(this);
    }


    /**
     * 일정과 기동 정리가 고를 상태인가. 기다리는 상태와 할 일로 내린 {@code DEFERRED} 다. {@code DEFERRED} 는 할 일이 닫힌 사건을 놓쳐 남지 않게 일정이 할 일을 다시
     * 본다(설계 「할 일 닫힘을 놓친 묶음」). 이 상태에서만 첫 줄의 {@code payment_wait_since} 를 적는다.
     */
    public boolean timed() {
        return waiting() || this == DEFERRED;
    }


    public boolean ended() {
        return ENDED.contains(this);
    }


    /** 사람이 결제 할 일을 닫았거나 결제를 그만둔 상태인가. */
    public boolean closedByUser() {
        return this == TODO_DONE || this == TODO_CLOSED || this == STOPPED;
    }


    /** 서버가 결제를 확인하고 닫은 상태인가. */
    public boolean confirmed() {
        return this == DONE || this == PAYMENT_CONFIRMED;
    }
}
