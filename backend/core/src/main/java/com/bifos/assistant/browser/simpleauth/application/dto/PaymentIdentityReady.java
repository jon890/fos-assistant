package com.bifos.assistant.browser.simpleauth.application.dto;

/** 결제 창에 넣을 본인 정보가 저장돼 있는지다. */
public enum PaymentIdentityReady {
    READY,
    /** 저장한 값이 없거나 칸이 빠졌다. 카드로 받는다. */
    MISSING,
    /** 저장 기능이나 그 사이트의 저장이 꺼져 있거나 한 시간 동안 쓸 수 있는 횟수를 다 썼다. */
    UNAVAILABLE
}
