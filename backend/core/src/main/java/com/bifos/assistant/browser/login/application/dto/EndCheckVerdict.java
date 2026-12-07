package com.bifos.assistant.browser.login.application.dto;

/** 카드가 읽은 로그인 끝 확인의 상태다(docs/features/browser/in-chat-login/design.md 의 「PR8 로그인 끝」). */
public enum EndCheckVerdict {
    /** 끝났다. */
    DONE,
    /** 끝을 확인하지 못했다. 사람이 "로그인을 마쳤어요" 를 누른다. */
    NOT_DONE,
    /** 끝 확인이 뒤에서 돈다. */
    PENDING
}
