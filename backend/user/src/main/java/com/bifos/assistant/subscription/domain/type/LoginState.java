package com.bifos.assistant.subscription.domain.type;

/** 버튼으로 연결하는 구독의 로그인 상태다(ChatGPT 와 Grok 구독 연결 설계 「상태를 두는 곳」). 연결이 끝난 로그인은 지우므로 값이 없다. */
public enum LoginState {
    /** 회사 화면의 승인을 기다린다. */
    WAITING,
    /** 회사 화면에서 거절했다. */
    DENIED,
    /** 코드의 시간이 지났다. */
    EXPIRED,
    /** 로그인은 됐지만 그 계정의 구독으로 쓸 수 없다. */
    UNSUPPORTED,
    /** 그 밖의 까닭으로 연결하지 못했다. 다시 연결하면 될 수 있다. */
    FAILED
}
