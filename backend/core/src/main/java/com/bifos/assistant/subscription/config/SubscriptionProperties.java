package com.bifos.assistant.subscription.config;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 개인 구독 토큰 반영의 설정이다(Claude 구독 설계 「토큰 반영」).
 *
 * @param reconcileOnStart 기동할 때 모든 에이전트를 한 번 맞추고 기다리던 로그인을 이어서 묻는가. 검사는 끄고 그 메서드를 직접 부른다
 * @param verifyRetryDelay 방금 받은 토큰이 거절됐을 때 한 번 더 확인하기까지 기다리는 시간
 */
@Validated
@ConfigurationProperties(prefix = "assistant.subscription")
public record SubscriptionProperties(@NotNull Boolean reconcileOnStart, @NotNull Duration verifyRetryDelay) {
}
