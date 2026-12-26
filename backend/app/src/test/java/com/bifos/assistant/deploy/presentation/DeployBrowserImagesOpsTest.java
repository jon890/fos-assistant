package com.bifos.assistant.deploy.presentation;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.domain.ServiceVersion;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FakeBrowserRuntime;
import com.bifos.assistant.testsupport.FakeBrowserService;
import com.bifos.assistant.testsupport.InternalResponseContract;
import com.bifos.assistant.testsupport.OverridableLiveProperties;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 운영 배포 검사가 부르는 브라우저 이미지 조회를 실제 HTTP 와 보안 필터로 본다. 토큰은 {@code application-test.yml} 의 받지 않기 검사 전용
 * 값이다.
 */
@BackendIntegrationTest
class DeployBrowserImagesOpsTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String PATH = "/internal/ops/browser-images";
    private static final String TOKEN = "test-deploy-token";
    private static final String COMMIT = "a".repeat(40);

    @LocalServerPort
    int port;

    @Autowired
    LiveProperties<BrowserProperties> browserProperties;

    @Autowired
    FakeBrowserRuntime runtime;

    @Autowired
    FakeBrowserService service;


    @AfterEach
    void tearDown() {
        service.versions(containerId -> new ServiceVersion(true, null));
    }


    @Test
    @DisplayName("배포 토큰이 없거나 틀리면 401 이다")
    void rejectsWithoutDeployToken() throws Exception {
        assertThat(get(null).statusCode()).isEqualTo(401);
        assertThat(get("Bearer wrong-token").statusCode()).isEqualTo(401);
        assertThat(get(TOKEN).statusCode()).as("Bearer 접두가 없다").isEqualTo(401);
    }


    @Test
    @DisplayName("브라우저 기능이 꺼져 있으면 기대 commit 은 null 이고 켜진 브라우저 목록은 비어 있다")
    void emptyWhenBrowserDisabled() throws Exception {
        HttpResponse<String> response = get("Bearer " + TOKEN);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode body = MAPPER.readTree(response.body());
        assertThat(body.get("expectedCommit").isNull()).isTrue();
        assertThat(body.get("browsers").isEmpty()).isTrue();
    }


    @Test
    @DisplayName("켜진 브라우저만 이미지 태그, 서비스가 알린 commit, 닿았는지를 담고 사용자 키와 주소는 담지 않는다")
    void listsRunningBrowsersOnly() throws Exception {
        OverridableLiveProperties.during(browserProperties, enabled().withImageCommit(COMMIT));
        runtime.plant("c-new", "b".repeat(64), true);
        runtime.image("c-new", "example/browser:new");
        runtime.plant("c-old", "c".repeat(64), true);
        runtime.image("c-old", "example/browser:old");
        runtime.plant("c-stopped", "d".repeat(64), false);
        service.versions(containerId -> "c-new".equals(containerId)
            ? new ServiceVersion(true, COMMIT)
            : ServiceVersion.UNREACHABLE);

        HttpResponse<String> response = get("Bearer " + TOKEN);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode body = MAPPER.readTree(response.body());
        assertThat(body.get("expectedCommit").asString()).isEqualTo(COMMIT);
        assertThat(body.get("browsers")).hasSize(2);
        JsonNode fresh = body.get("browsers").get(0);
        assertThat(fresh.get("image").asString()).isEqualTo("example/browser:new");
        assertThat(fresh.get("commit").asString()).isEqualTo(COMMIT);
        assertThat(fresh.get("reachable").asBoolean()).isTrue();
        JsonNode old = body.get("browsers").get(1);
        assertThat(old.get("image").asString()).isEqualTo("example/browser:old");
        assertThat(old.get("commit").isNull()).isTrue();
        assertThat(old.get("reachable").asBoolean()).isFalse();
        assertThat(response.body()).doesNotContain("b".repeat(64)).doesNotContain("192.0.2.10");
    }


    private BrowserProperties enabled() {
        return new BrowserProperties(
            true, "https://browser-proxy.example.test", "example/browser:new", "example-browser", 9999, "build/unused", "/example/browser-profiles",
            "/example/profile", 512, 1.0, 256, 128, 2, Duration.ofMinutes(10), Duration.ofSeconds(5), Duration.ofMinutes(30),
            Duration.ofMinutes(30), null, Duration.ofSeconds(10), 4, null);
    }


    private HttpResponse<String> get(String authorization) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + PATH))
            .timeout(Duration.ofSeconds(10))
            .GET();
        if (authorization != null) {
            builder.header("Authorization", authorization);
        }
        return InternalResponseContract.check(HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString()));
    }
}
