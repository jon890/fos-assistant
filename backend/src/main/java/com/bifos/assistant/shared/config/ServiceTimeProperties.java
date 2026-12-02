package com.bifos.assistant.shared.config;

import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;
import org.springframework.validation.annotation.Validated;

/** 서비스에서 날짜와 시각을 해석하는 시간대다. */
@Validated
@ConfigurationProperties("assistant.service-time")
public record ServiceTimeProperties(@Name("zone") String name) {

    public ServiceTimeProperties {
        if (name == null || !ZoneId.getAvailableZoneIds().contains(name)) {
            throw new IllegalStateException("assistant.service-time.zone must be an IANA time zone");
        }
    }


    public ZoneId zone() {
        return ZoneId.of(name);
    }
}
