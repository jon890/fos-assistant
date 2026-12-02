package com.bifos.assistant.usage.execution.domain;

import java.time.Instant;

/** 서비스 시간대의 날짜별로 합산할 실행 사용량이다. */
public record DailyCostRow(
    Instant startedAt,
    Long estimatedMicros,
    Long actualMicros,
    Long inputTokens,
    Long outputTokens,
    Long contextChars) {
}
