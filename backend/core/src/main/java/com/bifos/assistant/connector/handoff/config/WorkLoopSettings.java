package com.bifos.assistant.connector.handoff.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/** 새 로그인 전이를 끄더라도 이미 저장된 카드의 결과는 읽는다. */
@Validated
@ConfigurationProperties("assistant.work-loop")
public record WorkLoopSettings(@DefaultValue("true") boolean enabled) {
}
