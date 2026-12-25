package com.bifos.assistant.connector.handoff.application.dto;

/** 시간이 지나 닫힌 로그인 카드의 다시 열기 상태다. 웹은 이 값으로만 단추와 글을 정한다. 계약 {@code LoginReopenView} 와 값이 같다. */
public enum LoginReopen {
    /** 다시 열 수 있다. */
    AVAILABLE,
    /** 눌렀고 대화가 비기를 기다린다. */
    OPENING,
    /** 다시 열어 일을 이어 갔다. */
    REOPENED,
    /** 사이트가 로그인을 막아 다시 열지 않는다. */
    BLOCKED
}
