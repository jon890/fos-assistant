package com.bifos.assistant.admin.quality;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.testsupport.AdminHttpResponseContract;
import com.bifos.assistant.quality.taskoutcome.domain.TaskOutcomeJudge;
import com.bifos.assistant.shared.domain.type.UserRole;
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
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 맡긴 일이 한 번에 끝난 비율 API(docs/features/memory/task-knowledge/spec.md 의 REQ9)의 권한, 주별 합계, 비율의 분모, 응답에 사용자와
 * 그룹이 없는지를 본다.
 */
@BackendIntegrationTest
class TaskOutcomeApiTest {

    private static final SecretKey KEY = Keys.hmacShaKeyFor("test-secret-test-secret-test-secret-test-secret".getBytes(StandardCharsets.UTF_8));
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    /** 주 경계에 걸리지 않게 서비스 시간대의 수요일 낮으로 시계를 멈춘다. 실제 시각으로 돌면 월요일 00시 직후에 이번 주 기록이 지난주로 넘어간다. */
    private static final Instant NOW = LocalDateTime.of(2026, 11, 18, 12, 0).atZone(SEOUL).toInstant();
    private static final AtomicLong NEXT = new AtomicLong(98_900_000L + (System.nanoTime() % 1000) * 1000);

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
    private AppUser admin;
    private AppUser member;
    private String connector;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        admin = users.save(AppUser.of("outcome-admin-" + suffix + "@example.com", "관리자", 1L, UserRole.ADMIN));
        member = users.save(AppUser.of("outcome-member-" + suffix + "@example.com", "사용자", 1L, UserRole.MEMBER));
        connector = "report-shop-" + suffix;
    }


    @Test
    @DisplayName("MEMBER 는 거절당한다")
    void memberIsRejected() throws Exception {
        assertThat(get("/api/v1/admin/quality/task-outcomes", member).statusCode()).isEqualTo(403);
    }


    @Test
    @DisplayName("ADMIN 은 그룹을 합친 주별 일 수와 비율, 일당 token 을 받고, 비율은 그만둠과 판정하지 못한 일을 빼며 다른 규칙 버전은 세지 않는다")
    void reportsWeeklyTotals() throws Exception {
        LocalDate monday = NOW.atZone(SEOUL).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        Instant weekStart = monday.atStartOfDay(SEOUL).toInstant();
        Instant thisWeek = weekStart.plusSeconds(1800);
        Instant lastWeek = weekStart.minusSeconds(1800);
        outcome(admin.id(), "ONE_SHOT", 100, thisWeek, "1234abcd");
        outcome(member.id(), "FAILED", 300, thisWeek);
        outcome(member.id(), "ABANDONED", 50, thisWeek);
        outcome(member.id(), "UNDECIDED", 999, thisWeek);
        outcome(member.id(), TaskOutcomeJudge.VERSION - 1, "ONE_SHOT", 1, thisWeek, null);
        outcome(member.id(), "RETRIED", 70, lastWeek, "1234abcd");

        HttpResponse<String> response = get("/api/v1/admin/quality/task-outcomes?weeks=2&connector=" + connector, admin);

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        assertThat(body.path("weeks").asInt()).isEqualTo(2);
        JsonNode shop = body.path("connectors").get(0);
        assertThat(body.path("connectors")).hasSize(1);
        assertThat(shop.path("connector").stringValue()).isEqualTo(connector);
        assertThat(shop.path("pending").asLong()).isZero();
        JsonNode current = shop.path("weeks").get(0);
        assertThat(current.path("weekStart").stringValue()).isEqualTo(monday.toString());
        assertThat(current.path("tasks").asLong()).isEqualTo(4);
        assertThat(current.path("oneShot").asLong()).isEqualTo(1);
        assertThat(current.path("oneShotRate").asDouble()).isEqualTo(0.5);
        assertThat(current.path("tokensPerTask").asLong()).isEqualTo(150);
        JsonNode previous = shop.path("weeks").get(1);
        assertThat(previous.path("weekStart").stringValue()).as("서비스 시간대의 월요일 앞은 지난주다").isEqualTo(monday.minusWeeks(1).toString());
        assertThat(previous.path("retried").asLong()).isEqualTo(1);
        assertThat(previous.path("oneShotRate").asDouble()).isZero();
        assertThat(previous.path("playbookVersions").get(0).stringValue()).isEqualTo("1234abcd");
        assertThat(current.path("playbookVersions")).isEmpty();
        assertThat(response.body()).doesNotContain("userId", "groupId", "conversation", admin.email(), member.email(), "관리자", "사용자");
    }


    @Test
    @DisplayName("그만둔 일만 있는 주의 비율은 비어 있다")
    void leavesRateEmptyWithoutDenominator() throws Exception {
        outcome(member.id(), "ABANDONED", 10, NOW.minusSeconds(60));

        JsonNode body = json.readTree(get("/api/v1/admin/quality/task-outcomes?weeks=1&connector=" + connector, admin).body());

        JsonNode week = body.path("connectors").get(0).path("weeks").get(0);
        assertThat(week.path("tasks").asLong()).isEqualTo(1);
        assertThat(week.path("oneShotRate").isNull()).isTrue();
    }


    private void outcome(Long userId, String kind, long tokens, Instant endedAt) {
        outcome(userId, kind, tokens, endedAt, null);
    }


    private void outcome(Long userId, String kind, long tokens, Instant endedAt, String playbook) {
        outcome(userId, TaskOutcomeJudge.VERSION, kind, tokens, endedAt, playbook);
    }


    private void outcome(Long userId, int version, String kind, long tokens, Instant endedAt, String playbook) {
        long id = NEXT.incrementAndGet();
        String stored = "{\"v\":" + version + ",\"connector\":\"" + connector + "\",\"outcome\":\"" + kind + "\",\"tokens\":" + tokens
            + ",\"executionCount\":1,\"toolBlocked\":false,\"workaroundDone\":false,\"playbook\":" + json.valueToTree(playbook) + ",\"endedAt\":\"" + endedAt + "\"}";
        jdbc.update("""
            insert into agent_execution (id, user_id, conversation_id, profile_name, cost_mode, status, started_at, finished_at,
                event_observation, latency_ms, task_outcome, task_ended_at)
            values (?, ?, ?, 'outcome-test', 'SUBSCRIPTION', 'SUCCEEDED', ?, ?, 'OBSERVED', 0, ?, ?)
            """, id, userId, id, Timestamp.from(endedAt), Timestamp.from(endedAt), stored, Timestamp.from(endedAt));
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
