package com.bifos.assistant.usage.pricing.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * models.dev 가격표를 받아 오는 예약 작업의 설정이다(ADR-20261201 / pricing-sync).
 *
 * @param cron 받을 때가 됐는지 보는 주기. {@code -} 면 기동할 때의 받기까지 모두 끈다. 검사와 e2e 는 저장소의 표본 가격표를
 * 덮지 않게 끈다
 * @param sourceUrl 가격표를 받는 주소
 */
@Validated
@ConfigurationProperties(prefix = "assistant.pricing.sync")
public record PriceCatalogSyncProperties(String cron, String sourceUrl) {

    /** 예약 작업을 켰는지. Spring 의 cron 이 끄는 값 {@code -} 와 같은 뜻으로 읽는다. */
    public boolean enabled() {
        return cron != null && !cron.isBlank() && !"-".equals(cron.trim());
    }
}
