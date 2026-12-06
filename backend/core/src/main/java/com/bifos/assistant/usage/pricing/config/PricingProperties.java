package com.bifos.assistant.usage.pricing.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param catalogPath models.dev 카탈로그 파일의 경로. 비어 있으면 가격표를 받지도 읽지도 않는다. 백엔드가 이 파일을 받아
 * 바꾸므로 그 디렉터리는 쓸 수 있게 붙인다(ADR-20261201 / pricing-sync). 파일 하나만 붙이면 임시 파일의 이름을 바꿔
 * 교체하지 못하므로 디렉터리를 붙인다
 */
@Validated
@ConfigurationProperties(prefix = "assistant.pricing")
public record PricingProperties(String catalogPath) {
}
