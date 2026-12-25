package com.bifos.assistant.browser.login.application.dto;

import tools.jackson.databind.JsonNode;

/** 브라우저 서비스가 {@code login.watch} 구독으로 보내는 사건의 종류다. 모르는 종류는 {@code OTHER} 이고 받는 쪽이 버린다. */
public enum LoginWatchEvent {
    DIALOG_CLOSED("dialog_closed"),
    CHOICE("choice"),
    ALERT("alert"),
    SUBMITTED("submitted"),
    UNREAD("unread"),
    POPUP("popup"),
    DESTROYED("destroyed"),
    NAVIGATED("navigated"),
    DOCUMENT_REQUEST("document_request"),
    OTHER("");


    private final String wire;


    LoginWatchEvent(String wire) {
        this.wire = wire;
    }


    public static LoginWatchEvent of(JsonNode event) {
        String type = event.path("type").asString("");
        for (LoginWatchEvent value : values()) {
            if (value.wire.equals(type)) {
                return value;
            }
        }
        return OTHER;
    }
}
