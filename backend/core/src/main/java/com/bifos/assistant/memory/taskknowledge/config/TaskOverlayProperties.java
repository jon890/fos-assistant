package com.bifos.assistant.memory.taskknowledge.config;

import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** 절마다 덧대는 줄의 크기 상한이다. 넘으면 저장하지 않는다. */
@Validated
@ConfigurationProperties("assistant.task-knowledge.overlay")
public record TaskOverlayProperties(@Positive int maxLines, @Positive int aboutMax, @Positive int textMax) {
}
