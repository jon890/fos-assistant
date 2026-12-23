package com.bifos.assistant.browser.login.domain.type;

/** 스스로 누르기의 결과다. {@code REJUDGE} 는 누르지 않았지만 새 판단을 받게 했고, {@code NONE} 은 누르지 않았거나 눌렸는지 모른다. */
public enum AutoPressResult {
    PRESSED,
    REJUDGE,
    NONE
}
