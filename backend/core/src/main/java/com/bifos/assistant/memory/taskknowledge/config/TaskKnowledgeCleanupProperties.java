package com.bifos.assistant.memory.taskknowledge.config;

import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** 작업 지식 목록에서 정리 후보를 고르는 기준이다. */
@Validated
@ConfigurationProperties("assistant.task-knowledge")
public record TaskKnowledgeCleanupProperties(@Positive int staleDays, @Positive int overlapLimit, @Positive int failureThreshold) {
}
