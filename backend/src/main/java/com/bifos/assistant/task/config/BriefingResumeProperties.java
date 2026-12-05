package com.bifos.assistant.task.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * 아침 브리핑이 어제 멈춘 일을 짚는 설정이다(docs/features/proactive/resume-yesterday/design.md). 키는 {@code assistant.task.briefing-resume}
 * 이다.
 *
 * @param enabled 멈춘 일을 모아 브리핑에 넣는가. 끄면 연결이 없는 사람의 브리핑도 열지 않는다
 * @param window 멈춘 때가 이만큼 안인 일만 모은다
 */
@Validated
@ConfigurationProperties(prefix = "assistant.task.briefing-resume")
public record BriefingResumeProperties(@DefaultValue("true") boolean enabled, @DefaultValue("7d") Duration window) {

    /** 기간이 0 이하면 아무것도 모으지 못하는데 기동은 성공해 알아채지 못하므로 기동을 멈춘다. */
    public BriefingResumeProperties {
        if (window == null || window.isZero() || window.isNegative()) {
            throw new IllegalStateException("assistant.task.briefing-resume.window must be longer than zero: " + window);
        }
    }
}
