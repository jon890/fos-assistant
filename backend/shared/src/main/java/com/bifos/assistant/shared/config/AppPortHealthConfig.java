package com.bifos.assistant.shared.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * actuator 를 관리 포트로 옮긴 뒤에도 앱 포트의 {@code /actuator/health} 를 남긴다.
 *
 * <p>컨테이너 HEALTHCHECK, E2E, 브라우저 검사가 앱 포트의 이 경로를 부른다. Spring Boot 의 health 그룹 추가 경로는 한 마디만 받아
 * {@code /actuator/health} 를 직접 둘 수 없으므로, 앱 포트의 {@code /health}(application.yml 의 {@code app-port} 그룹)로
 * 넘긴다. 컨트롤러가 아니라 view controller 라 API 계약 대조에 들지 않는다.
 */
@Configuration
public class AppPortHealthConfig implements WebMvcConfigurer {

    /** application.yml 의 {@code management.endpoint.health.group.app-port.additional-path} 와 같은 경로다. */
    static final String APP_PORT_HEALTH_PATH = "/health";


    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        registry.addViewController("/actuator/health").setViewName("forward:" + APP_PORT_HEALTH_PATH);
    }
}
