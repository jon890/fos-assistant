package com.bifos.assistant.connector.payment.domain;

/** 결제 묶음의 종류다. 승인 카드가 있으면 인증 넘기기다. */
public enum PaymentKind {
    /** 승인 결제가 본인 확인을 요구해 사람에게 넘긴 묶음이다. */
    AUTH,
    /** 승인 카드 없이 결제 단추 앞의 주문서를 사람에게 넘긴 묶음이다. */
    ORDER_SHEET,
    /** 사람이 마지막 선택으로 맡겨 비서가 제출한 주문이다. */
    LAST_CHOICE
}
