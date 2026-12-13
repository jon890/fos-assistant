package com.bifos.assistant.connector.handoff.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** 웹에서 선택 카드를 표시할 수 있을 때부터 새 전이를 시작한다. */
@Validated
@ConfigurationProperties("assistant.work-loop")
public record WorkLoopSettings(boolean enabled) {
}
