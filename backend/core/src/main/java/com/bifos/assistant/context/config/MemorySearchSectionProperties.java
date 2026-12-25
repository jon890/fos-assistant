package com.bifos.assistant.context.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 질문과 관련된 기억 구역의 예산이다(ADR-20261015 / memory-hybrid-selection).
 *
 * <p>{@code maxItems} 는 구역에 싣는 항목 수의 상한이다. 0 이면 구역을 끈다.
 *
 * <p>{@code itemMaxChars} 는 구역에 실을 수 있는 본문의 최대 글자 수다. 이보다 긴 본문은 자르지 않고 색인에 둔다.
 *
 * <p>{@code maxChars} 는 머리 줄과 구분 줄까지 센 구역의 글자 수 예산이다.
 */
@Validated
@ConfigurationProperties(prefix = "assistant.context.search")
public record MemorySearchSectionProperties(
    @NotNull @Min(0) Integer maxItems, @NotNull @Min(0) Integer itemMaxChars, @NotNull @Min(0) Integer maxChars) {
}
