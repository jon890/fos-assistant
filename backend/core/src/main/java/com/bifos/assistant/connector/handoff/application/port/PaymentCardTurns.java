package com.bifos.assistant.connector.handoff.application.port;

import com.bifos.assistant.connector.action.domain.ConnectorAction;

/** 열린 결제 카드가 지금 누구의 차례인지 읽는 포트다. 구현은 {@code connector.payment} 다(docs/features/connectors/payment-handoff/design.md 의 「만료를 확인한 뒤의 브라우저 차례」). */
public interface PaymentCardTurns {

    /** 화면이 만료돼 비서가 이어 할 차례이고 사람이 화면을 보고 있지 않으면 참이다. 그동안 열린 카드는 브라우저를 붙들지 않는다. */
    boolean assistantTurn(ConnectorAction card);
}
