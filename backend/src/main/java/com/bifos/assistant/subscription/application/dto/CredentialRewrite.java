package com.bifos.assistant.subscription.application.dto;

/** 개인 구독 실행이 실패한 뒤 그 profile 에 토큰을 다시 쓴 결과다(Claude 구독 설계 「실패 분류」). */
public enum CredentialRewrite {
    /** 비공개 에이전트가 아니거나 주인의 항목이 쓸 수 있는 상태가 아니다. 아무것도 보내지 않았다. */
    NOT_ELIGIBLE,
    /** profile 의 값이 달라 고쳐 썼다. */
    CHANGED,
    /** 같은 번호의 값이 이미 있었다. */
    UNCHANGED,
    /** 플러그인 원본이 없거나, 대시보드가 거절했거나, 토큰을 풀지 못했거나, 대시보드를 부르지 못했다. */
    NOT_WRITTEN
}
