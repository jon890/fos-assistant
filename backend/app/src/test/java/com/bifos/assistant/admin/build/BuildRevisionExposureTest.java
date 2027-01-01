package com.bifos.assistant.admin.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.admin.build.application.BuildRevisionService;
import com.bifos.assistant.mcp.application.AgentTokenService;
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
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 앱 포트의 실제 인증 필터와 헬스 체크가 빌드 값을 다른 곳으로 내지 않는지 본다. */
@BackendIntegrationTest
class BuildRevisionExposureTest {
    private static final String PATH = "/api/v1/admin/build-revision";
    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    @LocalServerPort
    int port;

    @Value("${assistant.auth.jwt-secret}")
    String jwtSecret;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    BuildRevisionService revision;


    @Test
    @DisplayName("실제 앱 포트에서 관리자 토큰만 빌드 값을 받고 헬스 응답에 빌드 값이 없다")
    void onlyAdminOnAppPort() throws Exception {
        String suffix = UUID.randomUUID().toString();
        AppUser member = users.save(AppUser.of("revision-member-" + suffix + "@example.test", "회원", 1L, UserRole.MEMBER));
        AppUser admin = users.save(AppUser.of("revision-admin-" + suffix + "@example.test", "관리자", 1L, UserRole.ADMIN));
        var issued = tokens.issue("revision-" + suffix, "검사");
        try {
            assertRejected(get(PATH, null));
            assertRejected(get(PATH, jwt(member)));
            assertThat(tokens.authenticate(issued.rawToken()).tokenId()).isEqualTo(issued.token().id());
            assertRejected(get(PATH, issued.rawToken()));

            HttpResponse<String> response = get(PATH, jwt(admin));
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
            JsonNode body = json.readTree(response.body());
            assertThat(body.size()).isEqualTo(1);
            assertThat(body.has("sourceCommit")).isTrue();
            if (revision.sourceCommit() == null) {
                assertThat(body.path("sourceCommit").isNull()).isTrue();
            } else {
                assertThat(body.path("sourceCommit").asString()).isEqualTo(revision.sourceCommit());
            }
            HttpResponse<String> health = get("/actuator/health", null);
            assertThat(health.statusCode()).isEqualTo(200);
            assertThat(json.readTree(health.body()).path("status").asString()).isEqualTo("UP");
            assertThat(health.body()).doesNotContain("sourceCommit");
        } finally {
            tokens.revokeIssued(issued.token().id());
        }
    }


    private static void assertRejected(HttpResponse<String> response) {
        assertThat(response.statusCode()).isIn(401, 403);
        assertThat(response.body()).doesNotContain("sourceCommit");
    }


    private HttpResponse<String> get(String target, @Nullable String bearer) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + target)).GET();
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }


    private String jwt(AppUser user) {
        Instant now = Instant.now();
        return Jwts.builder().subject(user.email()).claim("name", user.displayName()).issuedAt(Date.from(now))
            .expiration(Date.from(now.plusSeconds(600))).signWith(Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8))).compact();
    }
}
