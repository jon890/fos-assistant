package com.bifos.assistant.browser.login.domain.type;

/** 저장한 로그인을 쓸 수 있는지다(docs/features/browser/in-chat-login/design.md 의 「PR2 저장 표」). */
public enum SavedLoginStatus {
    /** 쓸 수 있다. 그 값으로 로그인이 끝난 값이다. */
    READY,
    /**
     * 그 값으로 로그인한 적이 없어 확인 안 됨이다. 사이트가 로그인을 받지 않았거나, 받은 값을 넣지 않고 저장한 때다. 자동 로그인에는 {@link #READY} 처럼 쓰고,
     * 그 값으로 로그인이 한 번 끝나면 {@link #READY} 가 된다(in-chat-login 스펙 DECISION110, DECISION111).
     */
    UNVERIFIED,
    /** 비밀번호가 틀렸다는 화면이 확실히 나와 사람이 다시 로그인할 때까지 쓰지 않는다. */
    RECHECK;


    /** 다시 로그인과 바로 로그인에 쓸 수 있는 상태인가. {@link #RECHECK} 만 쓰지 않는다. */
    public boolean usable() {
        return this != RECHECK;
    }
}
