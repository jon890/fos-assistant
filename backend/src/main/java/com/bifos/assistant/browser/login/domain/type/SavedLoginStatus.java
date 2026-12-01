package com.bifos.assistant.browser.login.domain.type;

/** 저장한 로그인을 쓸 수 있는지다(docs/features/browser/in-chat-login/design.md 의 「PR2 저장 표」). */
public enum SavedLoginStatus {
    /** 쓸 수 있다. 새로 저장하거나 바꾸면 이 상태가 된다. */
    READY,
    /** 비밀번호가 틀렸다는 화면이 확실히 나와 사람이 다시 로그인할 때까지 쓰지 않는다. */
    RECHECK
}
