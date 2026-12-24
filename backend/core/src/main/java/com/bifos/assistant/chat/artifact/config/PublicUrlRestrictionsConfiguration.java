package com.bifos.assistant.chat.artifact.config;

import com.bifos.assistant.shared.net.PublicUrlRestrictions;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 링크 사진의 기존 설정을 공개 주소 읽기의 공용 정책으로 제공한다. */
@Configuration(proxyBeanMethods = false)
class PublicUrlRestrictionsConfiguration {

    @Bean
    PublicUrlRestrictions publicUrlRestrictions(LinkImageProperties properties) {
        return properties.publicUrlRestrictions();
    }
}
