package com.bifos.assistant.connector.payment.application.dto;

/** 넘겨받은 화면을 펼치거나 접은 신호다. */
public record HandoffViewRequest(State state) {

    /** 화면 상태다. */
    public enum State {
        OPENED,
        FOLDED
    }
}
