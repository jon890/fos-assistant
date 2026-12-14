package com.bifos.assistant.connector.payment.application.port;

import com.bifos.assistant.connector.action.domain.ConnectorAction;

/** 이전 주문이 결제됐는지 읽기 전용으로 확인한다. */
public interface RetiringOrderChecker {
    Result check(ConnectorAction action);


    enum Result {
        CONFIRMED,
        UNCONFIRMED,
        DEFERRED
    }
}
