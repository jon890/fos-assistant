package com.bifos.assistant.chat.starter.config;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 새 대화 화면의 추천 질문을 언제 어떻게 만들지 정한다(ADR-036).
 *
 * @param enabled 추천을 만들지. 거짓이면 늘 추천이 없다고 답한다
 * @param refreshAfter 대화를 마쳤을 때 이보다 오래된 추천만 다시 만든다
 * @param historyConversations 추천을 만들 때 읽는 최근 대화 수
 * @param retryAfterFailure 만들기가 실패한 뒤 같은 사용자와 에이전트의 추천을 다시 만들지 않는 시간. Hermes 가
 * 막혔을 때 화면이 다시 읽을 때마다 실패한 실행이 쌓이지 않게 한다
 */
@Validated
@ConfigurationProperties(prefix = "assistant.starters")
public record StarterProperties(
    @NotNull Boolean enabled, @NotNull Duration refreshAfter, @Positive int historyConversations, @NotNull Duration retryAfterFailure) {
}
