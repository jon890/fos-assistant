package com.bifos.assistant.followup.application.dto;

/**
 * 결제 할 일이 어디까지 왔는가다. 할 일 닫힘 사건을 놓친 결제 묶음을 일정과 기동 정리가 정리할 때 읽는다(docs/features/connectors/payment-handoff/design.md 의
 * 「할 일 닫힘을 놓친 묶음」).
 */
public enum PaymentTodoProgress {
    /** 아직 열려 있다. */
    OPEN,
    /** 끝냄으로 닫혔다. */
    DONE,
    /** 그만둠이나 거절로 닫혔다. */
    DROPPED,
    /** 할 일 줄이 없다. 평가 사용자 정리처럼 줄이 지워졌다. */
    MISSING
}
