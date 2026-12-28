package com.bifos.assistant.context.config;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Duration;
import java.util.Map;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 색인 층에 떼어 둘 자리의 몫과 Memory 와 결과 항목의 신선도 기준이다.
 *
 * <p>Memory 전체 상한과 요약 구역 예산은 이 설정에 두지 않는다. 관리자가 설치 전체 설정으로 바꾼다({@code MemoryContextSettings}).
 *
 * <p>{@code indexBudgetRatio} 는 상한을 나누는 수다. 4 면 상한의 1/4 까지를 색인 층 몫으로 먼저
 * 떼어 두고, 항상 층은 나머지 안에서 담는다. 색인이 그보다 짧으면 떼어 둔 자리가 남으므로 항상 층이
 * 그만큼 더 쓴다.
 *
 * <p>{@code resultStaleAfter} 는 결과가 끝난 시각과 묶음을 만든 시각의 차이가 이보다 크면 그 결과를 오래됐다고 보는
 * 시간이다(ADR-071).
 *
 * <p>{@code memoryStaleAfter} 는 Memory 를 고친 시각과 묶음을 만든 시각의 차이가 이보다 크면 오래됐다고 보는
 * 시간이다. {@code memoryCollectionStaleAfter} 에 collection 별 기준을 적으면 기본 기준보다 먼저 쓴다. 기준이
 * 0 이하면 그 Memory 의 신선도 판정을 끈다.
 */
@Validated
@ConfigurationProperties(prefix = "assistant.context")
public record ContextProperties(
    @Positive int indexBudgetRatio,
    @NotNull @DurationMin(nanos = 1) Duration resultStaleAfter,
    @NotNull Duration memoryStaleAfter,
    Map<String, Duration> memoryCollectionStaleAfter) {

    public ContextProperties {
        // YAML 은 빈 맵을 값으로 남기지 않아, 따로 정한 collection 이 없으면 칸이 비어 온다
        memoryCollectionStaleAfter = memoryCollectionStaleAfter == null ? Map.of() : Map.copyOf(memoryCollectionStaleAfter);
    }
}
