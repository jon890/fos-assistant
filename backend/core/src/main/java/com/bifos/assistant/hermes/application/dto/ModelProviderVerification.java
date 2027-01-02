package com.bifos.assistant.hermes.application.dto;

/** 받은 토큰으로 짧은 모델 요청을 한 번 보낸 답이다({@code POST /api/model-provider-credentials/verify}). */
public enum ModelProviderVerification {
    SUCCESS,
    /** 그 계정의 구독으로는 쓸 수 없다. */
    UNSUPPORTED,
    /** 구독 한도를 다 썼다. */
    QUOTA,
    /** 토큰이 거절됐다. */
    AUTH,
    /** 모델 이름이 거절됐다. */
    MODEL_REJECTED,
    /** 회사 장애이거나 답을 받지 못했다. */
    UNAVAILABLE
}
