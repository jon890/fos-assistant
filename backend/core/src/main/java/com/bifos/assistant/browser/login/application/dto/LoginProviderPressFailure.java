package com.bifos.assistant.browser.login.application.dto;

/** 사람이 고른 간편 로그인 버튼을 누르지 못한 단계의 확인된 까닭이다. 사이트 원문이나 인증값은 내지 않는다. */
public enum LoginProviderPressFailure {
    TAB_UNAVAILABLE,
    SCREEN_UNAVAILABLE,
    BUTTON_NOT_IDENTIFIED,
    BUTTON_UNAVAILABLE,
    SITE_CHANGED,
    PRESS_UNCONFIRMED
}
