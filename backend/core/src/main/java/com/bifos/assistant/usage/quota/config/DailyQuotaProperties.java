package com.bifos.assistant.usage.quota.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * 공용 계정의 하루 한도 설정이다(docs/features/admin/usage-daily-quota/design.md 의 DECISION5).
 *
 * @param defaultLimitMicros 관리자가 따로 정하지 않은 사용자의 하루 한도. 백만분의 1달러 단위이고 적지 않으면 50달러다
 */
@Validated
@ConfigurationProperties(prefix = "assistant.usage-quota")
public record DailyQuotaProperties(@DefaultValue("50000000") long defaultLimitMicros) {

    public DailyQuotaProperties {
        if (defaultLimitMicros < 0) {
            throw new IllegalStateException("assistant.usage-quota.default-limit-micros must be at least 0: " + defaultLimitMicros);
        }
    }
}
