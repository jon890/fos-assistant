package com.bifos.assistant.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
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
 * Spring Security 가 기동 때 기본 사용자와 무작위 비밀번호를 만들지 않는지 고정한다.
 *
 * <p>그 자동 설정은 {@code UserDetailsService} 빈을 만들며 "Using generated security password" 줄로 비밀번호를 로그에 찍는다.
 * 자동 설정을 제외하면 빈이 없고 그 줄도 나오지 않는다. 이 서비스는 HTTP Basic 과 폼 로그인을 쓰지 않으므로 기본 사용자는 쓸 곳이 없다.
 */
@BackendIntegrationTest
class DefaultUserDisabledTest {

    @LocalServerPort
    int appPort;

    @Value("${local.management.port}")
    int managementPort;

    @Autowired
    ConfigurableApplicationContext context;

    private final HttpClient client = HttpClient.newHttpClient();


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
            HttpResponse<String> response = get(port, "/api/v1/memories/1/revisions", basic);

            assertThat(response.statusCode()).as("port " + port + ": " + response.body()).isIn(401, 403);
        }
    }


    private HttpResponse<String> get(int port, String target, String basic) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + target))
            .header("Authorization", "Basic " + basic)
            .GET()
            .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
