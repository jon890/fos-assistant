package com.bifos.assistant.memory.config;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 기억 정비 작업의 설정이다(ADR-20261015 / memory-maintenance).
 *
 * @param archiveIdleDays 이 기간 동안 실리지도 읽히지도 않은 문서만 보관 규칙에 걸린다
 */
@Validated
@ConfigurationProperties(prefix = "assistant.memory.maintenance")
public record MemoryMaintenanceProperties(@Min(1) Integer archiveIdleDays) {

    public MemoryMaintenanceProperties {
        archiveIdleDays = archiveIdleDays == null ? 90 : archiveIdleDays;
    }
}
