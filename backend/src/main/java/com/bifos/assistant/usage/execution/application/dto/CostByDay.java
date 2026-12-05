package com.bifos.assistant.usage.execution.application.dto;

import java.time.Instant;
import java.time.LocalDate;

/** 서비스 시간대의 하루에 속하는 실행의 합계다. */
public record CostByDay(
    LocalDate day,
    Long executions,
    Long estimatedMicros,
    Long actualMicros,
    Long inputTokens,
    Long outputTokens,
    Double avgContextChars,
    Instant firstSeenAt,
    Instant lastSeenAt) {
}
