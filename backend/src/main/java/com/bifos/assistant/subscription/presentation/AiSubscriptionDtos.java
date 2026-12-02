package com.bifos.assistant.subscription.presentation;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 「AI 구독」 경로의 요청이다. 응답은 {@code AiSubscription} 을 그대로 쓴다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class AiSubscriptionDtos {

    /** 토큰 넣기 요청이다. 값을 로그에 남기지 않도록 {@code toString} 이 가린다. */
    public record SaveTokenRequest(String value) {

        @Override
        public String toString() {
            return "SaveTokenRequest[]";
        }
    }
}
