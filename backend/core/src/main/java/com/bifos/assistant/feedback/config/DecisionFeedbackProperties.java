package com.bifos.assistant.feedback.config;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 판단 피드백 기록의 보관 설정이다. 뜻은 {@code docs/features/proactive/proactive/flow.md} 의 「보관과 삭제」 가 갖는다.
 *
 * @param retention 사건을 남기는 기간
 */
@Validated
@ConfigurationProperties(prefix = "assistant.decision-feedback")
public record DecisionFeedbackProperties(@NotNull @DurationMin(nanos = 1) Duration retention) {
}
