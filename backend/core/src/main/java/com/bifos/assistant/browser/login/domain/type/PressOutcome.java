package com.bifos.assistant.browser.login.domain.type;

/** 누르기의 결과다. {@code NOT_SENT} 는 누르기 요청을 보내지 않아 눌리지 않은 것이 분명하고, {@code UNKNOWN} 은 보냈지만 눌렸는지 모른다. */
public enum PressOutcome {
    PRESSED,
    NOT_SENT,
    UNKNOWN
}
