package com.bifos.assistant.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionEvaluationReport;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.security.core.userdetails.UserDetailsService;

/**
 * actuator 를 어느 포트에 내는지 실제 HTTP 로 고정한다.
 *
 * <p>지표(/actuator/prometheus)는 인증 없이 관리 포트에서만 나온다. 앱 포트는 Hermes, 플러그인, 브라우저 망이 닿으므로 거기서는
 * 사용자 토큰이 있어도 지표가 나오면 안 된다. 컨테이너 헬스 체크는 앱 포트의 /actuator/health 를 부르므로 그 경로는 앱 포트에 남는다.
 *
 * <p>Spring Security 의 기본 사용자(무작위 비밀번호를 기동 로그에 찍는 자동 설정)를 만들지 않는지도 두 포트로 함께 본다.
 * 그 자동 설정을 제외하면 {@code UserDetailsService} 빈이 없고 "Using generated security password" 줄이 나오지 않는다.
 * 이 서비스는 HTTP Basic 과 폼 로그인을 쓰지 않으므로 기본 사용자는 쓸 곳이 없다.
 */
@BackendIntegrationTest
class ActuatorExposureTest {

    private static final String JWT_SECRET = "test-secret-test-secret-test-secret-test-secret";
    private static final String EMAIL = "metrics-reader@example.com";
    /** 지표 라벨에 들어가면 안 되는 경로 변수 값이다. 다른 숫자와 겹치지 않게 길게 둔다. */
    private static final long PATH_VARIABLE_VALUE = 918_273_645L;

    @LocalServerPort
    int appPort;

    @Value("${local.management.port}")
    int managementPort;

    @Autowired
    AppUserRepository users;

    @Autowired
    ConfigurableApplicationContext context;

    private final HttpClient client = HttpClient.newHttpClient();


    @Test
    @DisplayName("관리 포트는 앱 포트와 다르고, 인증 없이 JVM 메모리, GC, 스레드, 클래스 로더, 프로세스 지표를 낸다")
    void managementPortServesJvmMetricsWithoutAuthentication() throws Exception {
        assertThat(managementPort).isNotEqualTo(appPort);

        HttpResponse<String> response = get(managementPort, "/actuator/prometheus", null);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.body())
            .contains("jvm_memory_used_bytes{area=\"heap\"")
            .contains("jvm_memory_used_bytes{area=\"nonheap\"")
            .contains("jvm_gc_")
            .contains("jvm_threads_live_threads")
            .contains("jvm_classes_loaded_classes")
            .contains("process_cpu_usage")
            .contains("process_uptime_seconds");
    }


    @Test
    @DisplayName("앱 포트는 인증 없는 요청에도, 로그인한 사용자 토큰에도 지표를 내지 않는다")
    void appPortNeverServesMetrics() throws Exception {
        HttpResponse<String> anonymous = get(appPort, "/actuator/prometheus", null);
        HttpResponse<String> signedIn = get(appPort, "/actuator/prometheus", jwt(user()));

        assertThat(anonymous.statusCode()).as(anonymous.body()).isNotEqualTo(200);
        assertThat(anonymous.body()).doesNotContain("jvm_memory_used_bytes");
        assertThat(signedIn.statusCode()).as(signedIn.body()).isNotEqualTo(200);
        assertThat(signedIn.body()).doesNotContain("jvm_memory_used_bytes");
    }


    @Test
    @DisplayName("헬스 체크는 인증 없이 앱 포트의 /actuator/health 에서 UP 을 답한다")
    void appPortKeepsHealth() throws Exception {
        HttpResponse<String> response = get(appPort, "/actuator/health", null);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.body()).contains("\"status\":\"UP\"");
    }


    @Test
    @DisplayName("HTTP 요청 지표의 uri 라벨은 경로 템플릿이고 경로 변수 값과 사용자 이메일을 담지 않는다")
    void httpMetricsUseTemplatedUriWithoutUserValues() throws Exception {
        AppUser user = user();
        HttpResponse<String> call = get(appPort, "/api/v1/memories/" + PATH_VARIABLE_VALUE + "/revisions", jwt(user));
        assertThat(call.statusCode()).as("지표가 남도록 컨트롤러까지 닿아야 한다: " + call.body()).isNotEqualTo(401);

        String metrics = get(managementPort, "/actuator/prometheus", null).body();

        assertThat(metrics)
            .contains("http_server_requests_seconds_count")
            .contains("uri=\"/api/v1/memories/{id}/revisions\"")
            .doesNotContain(Long.toString(PATH_VARIABLE_VALUE))
            .doesNotContain(EMAIL)
            .doesNotContain("user_id");
    }


    @Test
    @DisplayName("기본 사용자를 만드는 UserDetailsService 자동 설정은 제외되고 그 빈은 컨텍스트에 없다")
    void doesNotCreateDefaultUserDetailsService() {
        ConditionEvaluationReport report = ConditionEvaluationReport.get(context.getBeanFactory());

        assertThat(report.getExclusions()).contains(UserDetailsServiceAutoConfiguration.class.getName());
        assertThat(context.getBeanNamesForType(UserDetailsService.class)).isEmpty();
    }


    @Test
    @DisplayName("옛 기본 사용자 이름 user 로 Basic 인증을 보내도 앱 포트와 관리 포트 모두 인증된 요청으로 받지 않는다")
    void rejectsBasicAuthenticationWithOldDefaultUser() throws Exception {
        String basic = Base64.getEncoder().encodeToString("user:any-password".getBytes(StandardCharsets.UTF_8));

        for (int port : new int[] {appPort, managementPort}) {
            HttpResponse<String> response = get(port, "/api/v1/memories/1/revisions", null, "Basic " + basic);

            assertThat(response.statusCode()).as("port " + port + ": " + response.body()).isIn(401, 403);
        }
    }


    private AppUser user() {
        return users.findByEmail(EMAIL).orElseGet(() -> users.save(AppUser.of(EMAIL, "지표 읽는 사람", 1L, UserRole.MEMBER)));
    }


    private HttpResponse<String> get(int port, String target, String bearer) throws Exception {
        return get(port, target, bearer, null);
    }


    private HttpResponse<String> get(int port, String target, String bearer, String authorization) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + target)).GET();
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }


    private static String jwt(AppUser user) {
        Instant now = Instant.now();
        return Jwts.builder()
            .subject(user.email())
            .claim("name", user.displayName())
            .issuedAt(Date.from(now))
            .expiration(Date.from(now.plusSeconds(600)))
            .signWith(Keys.hmacShaKeyFor(JWT_SECRET.getBytes(StandardCharsets.UTF_8)))
            .compact();
    }
}
