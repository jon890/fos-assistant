package com.bifos.assistant.subscription.domain.type;

/** 개인 구독 토큰 항목의 상태다(Claude 구독 설계 「토큰 보관」). */
public enum CredentialState {
    /** 입력됨. */
    ACTIVE,
    /** 거절됨. 실행이 인증 실패로 끝나 다시 넣어야 한다. */
    REJECTED,
    /** 지우는 중. 암호문을 비웠고 profile 에서 지우기를 기다린다. */
    REMOVING;


    /** 그 범주를 쓸 수 있는 상태인가. 「지우는 중」 이면 거짓이다. */
    public boolean usable() {
        return this == ACTIVE || this == REJECTED;
    }
}
