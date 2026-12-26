package com.bifos.assistant.quality.config;

import com.bifos.assistant.shared.config.LiveProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 품질 평가 설정의 {@link LiveProperties} 빈을 만든다. {@code core} 의 {@code LivePropertiesConfig} 는 이 모듈을 보지 못한다. */
@Configuration(proxyBeanMethods = false)
public class QualityLivePropertiesConfig {

    @Bean
    public LiveProperties<QualityProperties> qualityPropertiesLive(QualityProperties value) {
        return LiveProperties.fixed(QualityProperties.class, value);
    }
}
