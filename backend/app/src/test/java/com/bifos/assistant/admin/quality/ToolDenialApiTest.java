package com.bifos.assistant.admin.quality;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.action.domain.type.ActionDenyReason;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.AdminHttpResponseContract;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 서버가 플러그인 도구를 거절한 이유 API 의 권한, 기간, 묶음과 차례, 응답에 사용자와 인자가 없는지를 본다. */
@BackendIntegrationTest
class ToolDenialApiTest {

    private static final SecretKey KEY = Keys.hmacShaKeyFor("test-secret-test-secret-test-secret-test-secret".getBytes(StandardCharsets.UTF_8));
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    /** 모든 그룹을 합쳐 세므로 다른 테스트의 줄과 겹치지 않는 먼 날로 시계를 멈춘다. */
    private static final LocalDate TODAY = LocalDate.of(2034, 5, 17);
    private static final Instant NOW = LocalDateTime.of(2034, 5, 17, 12, 0).atZone(SEOUL).toInstant();
    private static final String PATH = "/api/v1/admin/quality/tool-denials";

    @LocalServerPort
    int port;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock clock;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private final List<String> dedupeKeys = new ArrayList<>();
    private AppUser admin;
    private AppUser member;
    private AppUser evaluation;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        admin = users.save(AppUser.of("denial-admin-" + suffix + "@example.com", "거절관리자", 1L, UserRole.ADMIN));
        member = users.save(AppUser.of("denial-member-" + suffix + "@example.com", "거절사용자", 2L, UserRole.MEMBER));
        evaluation = users.save(AppUser.of("denial-eval-" + suffix + "@example.com", "거절평가", 1L, UserRole.MEMBER));
        jdbc.update("update app_user set evaluation = true where id = ?", evaluation.id());
    }


    /** 합계가 정확한지 보므로 다음 테스트에 이 테스트의 줄을 남기지 않는다. */
    @AfterEach
    void removeRows() {
        dedupeKeys.forEach(key -> jdbc.update("delete from connector_action where dedupe_key = ?", key));
    }


    @Test
    @DisplayName("MEMBER 는 거절당한다")
    void memberIsRejected() throws Exception {
        assertThat(get(PATH, member).statusCode()).isEqualTo(403);
    }


    @Test
    @DisplayName("ADMIN 은 그룹을 합친 거절을 이유와 도구로 묶어 많은 것부터 받고, 허용한 호출과 평가 사용자의 호출은 세지 않는다")
    void groupsDenialsByReasonAndTool() throws Exception {
        denied(admin, "alpha", "search", ActionDenyReason.NOT_READY, NOW);
        denied(admin, "beta", "write", ActionDenyReason.READ_ONLY_RUN, NOW);
        denied(member, "beta", "write", ActionDenyReason.READ_ONLY_RUN, NOW);
        denied(member, "alpha", "send", ActionDenyReason.READ_ONLY_RUN, NOW);
        denied(member, "alpha", null, ActionDenyReason.UNDECLARED, NOW);
        denied(member, "alpha", null, ActionDenyReason.UNDECLARED, NOW);
        denied(evaluation, "alpha", "search", ActionDenyReason.NOT_READY, NOW);
        row(member, "alpha", "search", null, NOW);

        HttpResponse<String> response = get(PATH, admin);

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        assertThat(body.path("days").asInt()).as("기본은 30일이다").isEqualTo(30);
        assertThat(body.path("total").asLong()).isEqualTo(6);
        assertThat(body.path("reasons").findValuesAsString("reason")).containsExactly("READ_ONLY_RUN", "UNDECLARED", "NOT_READY");
        JsonNode first = body.path("reasons").get(0);
        assertThat(first.path("count").asLong()).isEqualTo(3);
        assertThat(first.path("tools")).hasSize(2);
        assertThat(first.path("tools").get(0).path("connector").stringValue()).isEqualTo("beta");
        assertThat(first.path("tools").get(0).path("title").stringValue()).as("제목을 읽지 못하면 id 다").isEqualTo("beta");
        assertThat(first.path("tools").get(0).path("tool").stringValue()).isEqualTo("write");
        assertThat(first.path("tools").get(0).path("count").asLong()).isEqualTo(2);
        assertThat(body.path("reasons").get(1).path("tools").get(0).path("tool").stringValue())
            .as("원래 이름을 확인하지 못한 호출은 등록 이름이다").isEqualTo("mcp__alpha__tool");
        assertThat(response.body()).doesNotContain("userId", "groupId", "conversation", "args", admin.email(), member.email(), "거절관리자",
            "거절사용자");
    }


    @Test
    @DisplayName("서비스 시간대의 오늘을 포함한 날 수로 세고, 범위 밖 날 수는 1과 90으로 맞춘다")
    void countsServiceDays() throws Exception {
        Instant today = TODAY.atStartOfDay(SEOUL).toInstant();
        denied(member, "alpha", "search", ActionDenyReason.NOT_READY, today);
        denied(member, "alpha", "search", ActionDenyReason.NOT_READY, today.minusSeconds(1));
        denied(member, "alpha", "search", ActionDenyReason.NOT_READY, TODAY.minusDays(90).atStartOfDay(SEOUL).toInstant());

        assertThat(total(1)).isEqualTo(1);
        assertThat(total(2)).isEqualTo(2);
        assertThat(total(0)).as("0 은 1일로 맞춘다").isEqualTo(1);
        assertThat(total(1000)).as("90일로 맞춰 90일 전 날은 세지 않는다").isEqualTo(2);
    }


    @Test
    @DisplayName("기간 안에 거절이 없으면 빈 목록을 받는다")
    void returnsEmptyWithoutDenials() throws Exception {
        JsonNode body = json.readTree(get(PATH + "?days=1", admin).body());

        assertThat(body.path("total").asLong()).isZero();
        assertThat(body.path("reasons").isArray()).isTrue();
        assertThat(body.path("reasons")).isEmpty();
    }


    private long total(int days) throws Exception {
        return json.readTree(get(PATH + "?days=" + days, admin).body()).path("total").asLong(-1);
    }


    private void denied(AppUser user, String connector, String tool, ActionDenyReason reason, Instant at) {
        row(user, connector, tool, reason, at);
    }


    /** 판정 줄 하나를 넣는다. 까닭이 없으면 허용한 호출이다. */
    private void row(AppUser user, String connector, String tool, ActionDenyReason reason, Instant at) {
        UUID id = UUID.randomUUID();
        String key = id.toString();
        dedupeKeys.add(key);
        jdbc.update("""
            insert into connector_action (public_id, user_id, connector_id, tool_name, hermes_tool, decision, deny_reason, passed,
                origin_execution_id, dedupe_key, args_sha256, created_at)
            values (?, ?, ?, ?, ?, ?, ?, ?, 1, ?, 'hash', ?)
            """, ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array(), user.id(),
            connector, tool, "mcp__" + connector + "__tool", reason == null ? "ALLOWED" : "DENIED", reason == null ? null : reason.name(),
            reason == null, key, Timestamp.from(at));
    }


    private HttpResponse<String> get(String path, AppUser user) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .header("Authorization", "Bearer " + token(user)).GET().build();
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
