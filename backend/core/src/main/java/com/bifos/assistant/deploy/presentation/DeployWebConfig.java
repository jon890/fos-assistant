package com.bifos.assistant.deploy.presentation;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** 배포 중 받지 않기의 요청 검사를 건다. 검사는 {@link OpensRun} 이 붙은 메서드만 본다. */
@Configuration
@RequiredArgsConstructor
class DeployWebConfig implements WebMvcConfigurer {
    private final OpensRunInterceptor interceptor;


    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(interceptor);
    }
}
