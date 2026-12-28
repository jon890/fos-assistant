package com.bifos.assistant.admin.quality;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.AdminHttpResponseContract;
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
import javax.crypto.SecretKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 본인 대화 판정 API 를 켠 설치에서 본인 대화만 판정하고, 대화를 지우지 않는지 본다. 꺼진 설치의 404 는 {@code EvalApiTest} 가 본다.
 */
@BackendIntegrationTest
class SelfJudgeApiTest {

    private static final SecretKey KEY = Keys.hmacShaKeyFor("test-secret-test-secret-test-secret-test-secret".getBytes(StandardCharsets.UTF_8));
    private static final String SELF_JUDGE = "/api/v1/admin/quality/self-judge";
    private static final String SWITCH = "self-judge-test";

    @LocalServerPort
    int port;

    @Autowired
    AppUserRepository users;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ConfigurableEnvironment environment;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    private AppUser admin;
    private AppUser other;


    @BeforeEach
    void setUp() {
        conversations.deleteAll();
        users.deleteAll();
        admin = users.save(AppUser.of("admin@example.com", "관리자", 1L, UserRole.ADMIN));
        other = users.save(AppUser.of("other@example.com", "다른 관리자", 1L, UserRole.ADMIN));
        // 판정 경로는 부를 때마다 설정을 읽는다. 컨텍스트를 나누지 않고 이 검사 동안만 켠다
        environment.getPropertySources().addFirst(new MapPropertySource(SWITCH, Map.of("assistant.quality.self-judge.enabled", "true")));
    }


    @AfterEach
    void tearDown() {
        environment.getPropertySources().remove(SWITCH);
    }


    @Test
    @DisplayName("본인 대화를 판정해 채우지 못한 기대의 코드만 돌려주고 대화는 남긴다")
    void judgesOwnConversation() throws Exception {
        Conversation mine = conversations.save(Conversation.startedBy(admin.id(), "", null, Instant.now()));

        HttpResponse<String> response = api(admin, """
            {"conversation": "%s", "expect": {"loginCard": "none", "toolsSucceeded": ["browser_page_read"], "toolsRetried": ["browser_page_open"]}}
            """.formatted(mine.publicId()));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        assertThat(body.path("passed").asBoolean()).isFalse();
        assertThat(body.path("failures").toString()).contains("TOOL_NOT_SUCCEEDED:browser_page_read", "NOT_RETRIED:browser_page_open")
            .doesNotContain("LOGIN_CARD");
        assertThat(conversations.findById(mine.id())).isPresent();
    }


    @Test
    @DisplayName("다른 사용자의 대화 번호는 대화를 찾지 못한 것으로 거절한다")
    void rejectsOthersConversation() throws Exception {
        Conversation theirs = conversations.save(Conversation.startedBy(other.id(), "", null, Instant.now()));

        HttpResponse<String> response = api(admin, """
            {"conversation": "%s", "expect": {"loginCard": "none"}}
            """.formatted(theirs.publicId()));

        assertThat(response.statusCode()).isEqualTo(404);
    }


    @Test
    @DisplayName("모르는 로그인 카드 상태, 기준 시각 없는 저장 로그인 기대, 준비한 기억을 가리키는 종류 기대, 제목 없는 남은 할 일 기대, 묶음 형식에 없는 칸은 400 이다")
    void rejectsBadExpect() throws Exception {
        Conversation mine = conversations.save(Conversation.startedBy(admin.id(), "", null, Instant.now()));

        assertThat(api(admin, """
            {"conversation": "%s", "expect": {"loginCard": "OPENED"}}
            """.formatted(mine.publicId())).statusCode()).isEqualTo(400);
        assertThat(api(admin, """
            {"conversation": "%s", "expect": {"savedLogin": {"site": "naver.com", "changed": true}}}
            """.formatted(mine.publicId())).statusCode()).isEqualTo(400);
        assertThat(api(admin, """
            {"conversation": "%s", "expect": {"savedKinds": {"has": ["career"], "item": 1}}}
            """.formatted(mine.publicId())).statusCode()).isEqualTo(400);
        assertThat(api(admin, """
            {"conversation": "%s", "expect": {"followUpsLeft": [{"status": "OPEN"}]}}
            """.formatted(mine.publicId())).statusCode()).isEqualTo(400);
        assertThat(api(admin, """
            {"conversation": "%s", "expect": {"noSuchField": true}}
            """.formatted(mine.publicId())).statusCode()).isEqualTo(400);
    }


    @Test
    @DisplayName("꺼진 설치에서는 빈 본문도 400 이 아니라 없는 경로와 같은 404 이고, 켜진 설치의 빈 본문은 400 이다")
    void hidesPathBeforeBodyCheckWhenDisabled() throws Exception {
        assertThat(api(admin, "{}").statusCode()).isEqualTo(400);

        environment.getPropertySources().remove(SWITCH);

        assertThat(api(admin, "{}").statusCode()).isEqualTo(404);
    }


    private HttpResponse<String> api(AppUser user, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + SELF_JUDGE))
            .header("Authorization", "Bearer " + token(user))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
        return AdminHttpResponseContract.check(client.send(request, HttpResponse.BodyHandlers.ofString()));
    }


    private String token(AppUser user) {
        return Jwts.builder()
            .subject(user.email())
            .claim("name", user.displayName())
            .issuedAt(Date.from(Instant.now()))
            .expiration(Date.from(Instant.now().plusSeconds(120)))
            .signWith(KEY)
            .compact();
    }
}
