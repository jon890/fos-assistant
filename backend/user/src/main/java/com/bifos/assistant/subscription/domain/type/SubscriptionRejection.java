package com.bifos.assistant.subscription.domain.type;

/** 버튼으로 연결한 구독이 거절된 까닭이다(ChatGPT 와 Grok 구독 연결 설계 「저장」). */
public enum SubscriptionRejection {
    /** 다시 로그인해야 한다. */
    RELOGIN,
    /** 그 계정의 구독으로는 쓸 수 없다. */
    UNSUPPORTED
}
