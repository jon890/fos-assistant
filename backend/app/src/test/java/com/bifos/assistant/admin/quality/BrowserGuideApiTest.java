package com.bifos.assistant.admin.quality;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.testsupport.AdminHttpResponseContract;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TestPlaybookData;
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
 * 브라우저 공통 요령을 먼저 읽은 비율 API({@code docs/features/browser/browser-playbook/spec.md} 의 REQ7)의 권한, 주 나눔, 앞 turn 읽음, 맡은
 * 에이전트, 평가 사용자 제외, 공통 요령 변경일을 본다.
 */
@BackendIntegrationTest
class BrowserGuideApiTest {

    private static final SecretKey KEY = Keys.hmacShaKeyFor("test-secret-test-secret-test-secret-test-secret".getBytes(StandardCharsets.UTF_8));
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    /** 다른 테스트의 실행과 겹치지 않는 먼 수요일 낮으로 시계를 멈춘다. */
    private static final Instant NOW = LocalDateTime.of(2031, 3, 12, 12, 0).atZone(SEOUL).toInstant();
    private static final AtomicLong NEXT = new AtomicLong(97_900_000L + (System.nanoTime() % 1000) * 1000);
    private static final String PAGE_READ = "mcp__fos_assistant__browser_page_read";
    private static final String READ_TOOL = "mcp__fos_assistant__task_knowledge_read";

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
    private long guideId;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        admin = users.save(AppUser.of("guide-admin-" + suffix + "@example.com", "관리자", 1L, UserRole.ADMIN));
        member = users.save(AppUser.of("guide-member-" + suffix + "@example.com", "사용자", 1L, UserRole.MEMBER));
        TestPlaybookData.seedCommon(jdbc);
        guideId = jdbc.queryForObject("select id from memory where document_key = 'browser--file--main'", Long.class);
    }


    @Test
    @DisplayName("MEMBER 는 거절당한다")
    void memberIsRejected() throws Exception {
        assertThat(get("/api/v1/admin/quality/browser-guide", member).statusCode()).isEqualTo(403);
    }


    @Test
    @DisplayName("ADMIN 은 주별로 먼저 읽은 실행 수와 비율을 받고, 앞 turn 읽음은 대화 turn 에만 쓰며 평가 사용자와 판정 불가는 분모에서 뺀다")
    void reportsWeeklyRate() throws Exception {
        LocalDate monday = NOW.atZone(SEOUL).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        Instant thisWeek = monday.atStartOfDay(SEOUL).toInstant().plusSeconds(3600);
        Instant lastWeek = thisWeek.minusSeconds(7 * 24 * 3600);
        long conversation = NEXT.incrementAndGet();

        long first = execution(member.id(), conversation, null, thisWeek);
        call(first, 1, READ_TOOL, null, "r1");
        read(first, "r1");
        call(first, 3, PAGE_READ, null, "p1");
        long second = execution(member.id(), conversation, null, thisWeek.plusSeconds(60));
        call(second, 1, PAGE_READ, null, "p2");
        long child = execution(member.id(), conversation, first, thisWeek.plusSeconds(120));
        call(child, 1, PAGE_READ, null, "p3");
        long undecided = execution(member.id(), NEXT.incrementAndGet(), null, thisWeek.plusSeconds(180));
        start(undecided, 1, "tool_call", "u1");
        call(undecided, 2, READ_TOOL, null, "r2");
        read(undecided, "r2");
        call(undecided, 4, PAGE_READ, null, "p4");
        long tabsOnly = execution(member.id(), NEXT.incrementAndGet(), null, thisWeek.plusSeconds(240));
        call(tabsOnly, 1, "mcp__fos_assistant__browser_tabs", null, "t1");
        long previous = execution(member.id(), NEXT.incrementAndGet(), null, lastWeek);
        call(previous, 1, "tool_call", "browser_page_click", "b1");
        AppUser evaluation = users.save(AppUser.of("guide-eval-" + UUID.randomUUID() + "@example.com", "평가", 1L, UserRole.MEMBER));
        jdbc.update("update app_user set evaluation = true where id = ?", evaluation.id());
        call(execution(evaluation.id(), NEXT.incrementAndGet(), null, thisWeek), 1, PAGE_READ, null, "e1");

        HttpResponse<String> response = get("/api/v1/admin/quality/browser-guide?weeks=2", admin);

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode current = json.readTree(response.body()).path("weeks").get(0);
        assertThat(current.path("weekStart").stringValue()).isEqualTo(monday.toString());
        assertThat(current.path("runs").asLong()).as("첫 turn, 앞 turn 이 읽은 둘째 turn, 앞 turn 을 쓰지 않는 맡은 에이전트").isEqualTo(3);
        assertThat(current.path("readFirst").asLong()).isEqualTo(2);
        assertThat(current.path("undecided").asLong()).isEqualTo(1);
        assertThat(current.path("rate").asDouble()).isEqualTo(2.0 / 3);
        JsonNode last = json.readTree(response.body()).path("weeks").get(1);
        assertThat(last.path("runs").asLong()).as("중계 도구로 부른 누르기도 화면 도구다").isEqualTo(1);
        assertThat(last.path("readFirst").asLong()).isZero();
        assertThat(response.body()).doesNotContain("userId", "groupId", "conversation", member.email(), "사용자");
    }


    @Test
    @DisplayName("실행이 없는 주의 비율은 비어 있고, 공통 요령을 바꾼 날짜가 그 주에 보인다")
    void showsGuideChangeDates() throws Exception {
        jdbc.update("update memory set accepted_at = ? where id = ?", Timestamp.from(NOW.minusSeconds(60)), guideId);

        JsonNode week = json.readTree(get("/api/v1/admin/quality/browser-guide?weeks=1", admin).body()).path("weeks").get(0);

        assertThat(week.path("runs").asLong()).isZero();
        assertThat(week.path("rate").isNull()).isTrue();
        assertThat(week.path("guideChangeDates").valueStream().map(JsonNode::stringValue))
            .containsExactly(NOW.atZone(SEOUL).toLocalDate().toString());
    }


    private long execution(Long userId, long conversationId, Long parentId, Instant startedAt) {
        long id = NEXT.incrementAndGet();
        jdbc.update("""
            insert into agent_execution (id, user_id, conversation_id, parent_execution_id, root_execution_id, profile_name, cost_mode, status,
                started_at, finished_at, event_observation, latency_ms)
            values (?, ?, ?, ?, ?, 'guide-test', 'SUBSCRIPTION', 'SUCCEEDED', ?, ?, 'OBSERVED', 0)
            """, id, userId, conversationId, parentId, parentId, Timestamp.from(startedAt), Timestamp.from(startedAt));
        return id;
    }


    /** 시작과 완료 사건 한 쌍이다. 완료 사건은 다음 순번이다. */
    private void call(long executionId, int sequence, String tool, String called, String callId) {
        start(executionId, sequence, tool, callId);
        jdbc.update("""
            insert into execution_event (execution_id, sequence, event_type, tool_name, called_tool_name, tool_call_id, occurred_at)
            values (?, ?, 'TOOL_COMPLETED', ?, ?, ?, ?)
            """, executionId, sequence + 1, tool, called, callId, Timestamp.from(NOW));
    }


    private void start(long executionId, int sequence, String tool, String callId) {
        jdbc.update("""
            insert into execution_event (execution_id, sequence, event_type, tool_name, tool_call_id, occurred_at)
            values (?, ?, 'TOOL_STARTED', ?, ?, ?)
            """, executionId, sequence, tool, callId, Timestamp.from(NOW));
    }


    private void read(long executionId, String callId) {
        jdbc.update("""
            insert into execution_context_source (execution_id, position, source, source_ref, body_mode, freshness, tool_call_id, created_at)
            values (?, 0, 'TASK_KNOWLEDGE_READ', ?, 'INLINE', 'UNKNOWN', ?, ?)
            """, executionId, "file:" + guideId + "#all@r1", callId, Timestamp.from(NOW));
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
