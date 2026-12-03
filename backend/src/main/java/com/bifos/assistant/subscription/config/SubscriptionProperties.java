package com.bifos.assistant.subscription.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 개인 구독 토큰 반영의 설정이다(Claude 구독 설계 「토큰 반영」).
 *
 * @param reconcileOnStart 기동할 때 모든 에이전트를 한 번 맞추는가. 기본은 참이다. 검사는 끄고 그 메서드를 직접 부른다
 */
@Validated
@ConfigurationProperties(prefix = "assistant.subscription")
public record SubscriptionProperties(Boolean reconcileOnStart) {

    public SubscriptionProperties {
        reconcileOnStart = reconcileOnStart == null ? Boolean.TRUE : reconcileOnStart;
    }
}
