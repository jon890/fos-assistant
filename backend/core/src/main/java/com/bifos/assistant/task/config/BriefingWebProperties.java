package com.bifos.assistant.task.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * 아침 브리핑이 웹 서비스를 읽는 설정이다(docs/features/proactive/briefing-personalization/design.md 의 「서비스마다의 시간과 결과(PR3)」). 키는
 * {@code assistant.task.briefing-web} 이다.
 *
 * @param readLimit 서비스 하나를 읽는 시간 상한. 그 서비스의 첫 열기 시도부터 세고, 넘으면 그 서비스는 「읽지 못했어요」 다
 * @param capacityWait 브라우저를 켤 자리가 없을 때 한 번의 열기가 자리를 기다리는 상한
 */
@Validated
@ConfigurationProperties(prefix = "assistant.task.briefing-web")
public record BriefingWebProperties(@DefaultValue("5m") Duration readLimit, @DefaultValue("20s") Duration capacityWait) {

    /** 상한이 0 이하면 웹 서비스를 하나도 읽지 못하는데 기동은 성공해 알아채지 못하므로 기동을 멈춘다. */
    public BriefingWebProperties {
        if (readLimit == null || readLimit.isZero() || readLimit.isNegative()) {
            throw new IllegalStateException("assistant.task.briefing-web.read-limit must be longer than zero: " + readLimit);
        }
        if (capacityWait == null || capacityWait.isNegative()) {
            throw new IllegalStateException("assistant.task.briefing-web.capacity-wait must not be negative: " + capacityWait);
        }
    }
}
