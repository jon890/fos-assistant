package com.bifos.assistant.shared.config;

import com.bifos.assistant.shared.auth.AgentTokenFilter;
import com.bifos.assistant.shared.auth.ControlPlaneJwtFilter;
import jakarta.servlet.DispatcherType;
import org.springframework.boot.actuate.autoconfigure.web.server.ManagementPortType;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
public class SecurityConfig {

    @Bean
    public FilterRegistrationBean<ControlPlaneJwtFilter> disableDirectJwtFilterRegistration(
        ControlPlaneJwtFilter jwtFilter) {
        FilterRegistrationBean<ControlPlaneJwtFilter> registration = new FilterRegistrationBean<>(jwtFilter);
        registration.setEnabled(false);
        return registration;
    }


    @Bean
    public FilterRegistrationBean<AgentTokenFilter> disableDirectAgentTokenFilterRegistration(
        AgentTokenFilter agentTokenFilter) {
        FilterRegistrationBean<AgentTokenFilter> registration = new FilterRegistrationBean<>(agentTokenFilter);
        registration.setEnabled(false);
        return registration;
    }


    @Bean
    public SecurityFilterChain filterChain(
        HttpSecurity http, ControlPlaneJwtFilter jwtFilter, AgentTokenFilter agentTokenFilter, Environment environment)
        throws Exception {
        requireSeparateManagementPort(environment);
        return http.csrf(csrf -> csrf.disable())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth.dispatcherTypeMatchers(DispatcherType.ASYNC)
                .permitAll()
                // 앱 포트의 헬스 체크는 /actuator/health 가 /health 로 넘겨 답한다(AppPortHealthConfig)
                .requestMatchers("/actuator/health", "/actuator/health/**", "/health")
                .permitAll()
                // 지표는 관리 포트에만 있다. 앱 포트에는 actuator 처리기가 없어 이 경로가 404 다(ActuatorExposureTest).
                // 두 포트가 같으면 requireSeparateManagementPort 가 기동을 멈춘다. 관리 포트에 닿는 망은 운영이 Prometheus 쪽으로만 연다
                .requestMatchers(HttpMethod.GET, "/actuator/prometheus")
                .permitAll()
                .requestMatchers("/api/v1/me")
                .permitAll()
                // 로그인 판정은 아직 아무 사용자도 없는 시점에 돈다.
                // 그 경로가 받는 토큰은 따로라 SignInController 가 직접 검사한다.
                .requestMatchers("/api/v1/signin/allowed", "/api/v1/signin/completed")
                .permitAll()
                // 단추로 연결한 플러그인이 부르는 토큰 통로다. 경로의 표식이 인증이고 ConnectorOAuthSigner 가 확인한다.
                .requestMatchers(HttpMethod.GET, "/internal/connector-token/*")
                .permitAll()
                // 본문의 일회성 ticket은 claim controller가 직접 인증한다.
                .requestMatchers(HttpMethod.POST, "/internal/connector-executions/claim")
                .permitAll()
                // support는 controller에서 서비스 Bearer만 인증한다.
                .requestMatchers(HttpMethod.POST, "/internal/connector-executions/support")
                .permitAll()
                // 운영 정기 작업의 재시작 조회는 controller 에서 서비스 Bearer 만 인증한다.
                .requestMatchers(HttpMethod.GET, "/internal/ops/connector-restart")
                .permitAll()
                // 운영 배포의 받지 않기 켜기, 조회, 풀기는 controller 에서 서비스 Bearer 만 인증한다.
                .requestMatchers("/internal/ops/deploy-intake/**")
                .permitAll()
                // 운영 배포 검사의 브라우저 이미지 조회도 같은 배포 토큰을 controller 에서 인증한다.
                .requestMatchers(HttpMethod.GET, "/internal/ops/browser-images")
                .permitAll()
                // 로컬 평가 결과 받기는 controller 에서 결과 올리기 전용 인증값만 인증한다.
                .requestMatchers(HttpMethod.POST, "/internal/eval-imports")
                .permitAll()
                // 실행기가 부르는 연결 값 받기다. 본문의 일회용 값 표식이 인증이고 ConnectorCredentials 가 확인한다.
                .requestMatchers(HttpMethod.POST, "/internal/connector-values")
                .permitAll()
                // 원격 플러그인의 Control Plane 중계다. 경로의 서명한 표식과 도구 호출의 값 표식이 인증이고 ConnectorRelay 가 확인한다.
                .requestMatchers(HttpMethod.POST, "/internal/connector-relay/*")
                .permitAll()
                .requestMatchers(HttpMethod.GET, "/internal/connector-relay/*")
                .permitAll()
                .requestMatchers(HttpMethod.DELETE, "/internal/connector-relay/*")
                .permitAll()
                // 원고 저장 worker 의 범위 ticket 은 authorize controller 가 직접 인증한다.
                .requestMatchers(HttpMethod.POST, "/internal/content-draft-jobs/authorize")
                .permitAll()
                .requestMatchers(
                    "/internal/hermes/attachment-inspect",
                    "/internal/hermes/attachment-inspect/validate",
                    "/internal/hermes/generated-image",
                    "/internal/hermes/image-source",
                    "/internal/hermes/quality-model-calls",
                    "/internal/hermes/model-trace",
                    "/internal/hermes/product-page-browser",
                    "/internal/hermes/found-links")
                .hasRole("MCP")
                .anyRequest()
                .authenticated())
            .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class)
            .addFilterBefore(agentTokenFilter, ControlPlaneJwtFilter.class)
            .build();
    }


    /**
     * 관리 포트가 앱 포트와 같으면 기동을 멈춘다. 같으면 actuator 가 앱 포트에 붙어, 인증 없이 받는 지표 경로가 Hermes, 플러그인,
     * 브라우저 망이 닿는 앱 포트로 나간다. 관리 포트를 끈 경우(음수)는 지표가 나가지 않으므로 받는다.
     */
    static void requireSeparateManagementPort(Environment environment) {
        if (ManagementPortType.get(environment) == ManagementPortType.SAME) {
            throw new IllegalStateException(
                "management.server.port 는 server.port 와 달라야 한다. 같으면 인증 없는 지표가 앱 포트로 나간다");
        }
    }
}
