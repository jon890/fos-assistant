package com.bifos.assistant.connector.plan.application.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Map;

/** 화면에서 본 계획의 시각과 확인한 조건이다. */
public record StartWorkPlanRequest(@NotNull Instant plannedAt, @Size(max = 3) Map<String, String> choices) {
}
