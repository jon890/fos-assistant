package com.bifos.assistant.usage.quota;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.people.domain.AllowedPerson;
import com.bifos.assistant.people.infra.AllowedPersonRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.AdminHttpResponseContract;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.pricing.domain.ExecutionCost;
import com.bifos.assistant.usage.quota.application.DailyQuotaService;
import com.bifos.assistant.usage.quota.application.dto.DailyQuota;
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
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 사람마다 오늘 공용 계정으로 쓴 금액을 세는 범위와, 관리자만 하루 한도를 읽고 바꾸는 것을 확인한다. */
@BackendIntegrationTest
class DailyQuotaAdminTest {

    private static final SecretKey KEY = Keys.hmacShaKeyFor("test-secret-test-secret-test-secret-test-secret".getBytes(StandardCharsets.UTF_8));

    /** 서비스 시간대(KST)의 2026-12-10 0시, 그날 낮, 다음 0시다. 기계의 시간대와 상관없다. */
    private static final Instant MIDNIGHT = Instant.parse("2026-12-09T15:00:00Z");
    private static final Instant NOON = Instant.parse("2026-12-10T03:00:00Z");
    private static final Instant NEXT_MIDNIGHT = Instant.parse("2026-12-10T15:00:00Z");
    private static final long DEFAULT_LIMIT = 50_000_000L;

    @LocalServerPort
    int port;

    @Autowired
    TestClock clock;

    @Autowired
    AllowedPersonRepository people;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    DailyQuotaService quotas;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private AppUser admin;
    private AppUser member;
    private AllowedPerson person;


    @BeforeEach
    void setUp() {
        jdbc.update("delete from subagent_usage_job");
        executions.deleteAll();
        people.deleteAll();
        users.deleteAll();
        admin = users.save(AppUser.of("admin@example.com", "관리자", 1L, UserRole.ADMIN));
        member = users.save(AppUser.of("member@example.com", "사용자", 1L, UserRole.MEMBER));
        person = people.save(AllowedPerson.of("member@example.com", "사용자", "member"));
        clock.set(NOON);
    }


    @Test
    @DisplayName("오늘 시작한 공용 실행과 그 하위 에이전트만 더하고, 자기 구독, 품질 평가, 구분이 없는 옛 실행, 다른 사용자의 실행은 뺀다")
    void sumsOnlySharedExecutionsAndTheirSubagents() {
        AgentExecution shared = finished(member, QuotaScope.SHARED, NOON, 1_000_000L);
        subagent(shared, "DONE", 200_000L);
        finished(member, QuotaScope.SHARED, NOON, 30_000L);
        AgentExecution personal = finished(member, QuotaScope.PERSONAL, NOON, 5_000_000L);
        subagent(personal, "DONE", 5_000_000L);
        finished(member, QuotaScope.EVALUATION, NOON, 6_000_000L);
        finished(member, null, NOON, 7_000_000L);
        finished(admin, QuotaScope.SHARED, NOON, 8_000_000L);

        DailyQuota quota = quotaOf(member);

        assertThat(quota.usedMicros()).isEqualTo(1_230_000L);
        assertThat(quota.unpricedCount()).isZero();
        assertThat(quota.limitMicros()).isEqualTo(DEFAULT_LIMIT);
        assertThat(quota.defaultLimit()).isTrue();
        assertThat(quota.resetsAt()).isEqualTo(NEXT_MIDNIGHT);
    }


    @Test
    @DisplayName("서비스 시간대의 0시에 시작한 실행부터 오늘이고, 0시가 지나면 다시 0원이다")
    void countsFromServiceMidnight() {
        finished(member, QuotaScope.SHARED, MIDNIGHT.minusMillis(1), 1L);
        finished(member, QuotaScope.SHARED, MIDNIGHT, 10L);
        finished(member, QuotaScope.SHARED, NEXT_MIDNIGHT.minusMillis(1), 100L);
        finished(member, QuotaScope.SHARED, NEXT_MIDNIGHT, 1_000L);

        clock.set(NEXT_MIDNIGHT.minusMillis(1));
        assertThat(quotaOf(member).usedMicros()).isEqualTo(110L);

        clock.set(NEXT_MIDNIGHT);
        assertThat(quotaOf(member).usedMicros()).isEqualTo(1_000L);
    }


    @Test
    @DisplayName("끝났는데 금액이 없는 실행과 확인에 실패한 하위 에이전트만 미확인으로 세고, 도는 실행과 읽는 중인 하위 에이전트는 세지 않는다")
    void countsUnpriced() {
        AgentExecution unpriced = finished(member, QuotaScope.SHARED, NOON, null);
        subagent(unpriced, "EXPIRED", null);
        subagent(unpriced, "DONE", null);
        subagent(unpriced, "WAITING", null);
        executions.save(builder(member, QuotaScope.SHARED, NOON).status(ExecutionStatus.RUNNING).hermesRunId("run-live").build());
        executions.save(builder(member, QuotaScope.SHARED, NOON).status(ExecutionStatus.FAILED).build());

        DailyQuota quota = quotaOf(member);

        assertThat(quota.usedMicros()).isZero();
        assertThat(quota.unpricedCount()).isEqualTo(3L);
    }


    @Test
    @DisplayName("답이 막 끝나 모델 왕복을 기다리는 실행은 금액이 비어도 미확인으로 세지 않고, 받은 금액은 합에 더한다")
    void doesNotCountAwaitingRunsAsUnpriced() {
        AgentExecution empty = finished(member, QuotaScope.SHARED, NOON, null);
        AgentExecution partial = finished(member, QuotaScope.SHARED, NOON, 700L);
        jdbc.update("UPDATE agent_execution SET cost_basis = 'AWAITING_CALLS' WHERE id IN (?, ?)", empty.id(), partial.id());
        AgentExecution unknown = finished(member, QuotaScope.SHARED, NOON, null);
        jdbc.update("UPDATE agent_execution SET cost_basis = 'NO_USAGE' WHERE id = ?", unknown.id());

        DailyQuota quota = quotaOf(member);

        assertThat(quota.usedMicros()).isEqualTo(700L);
        assertThat(quota.unpricedCount()).as("사용량을 끝내 받지 못한 실행만 센다").isEqualTo(1);
    }


    @Test
    @DisplayName("관리자는 사람 목록에서 오늘 금액과 한도를 보고, 아직 들어온 적이 없는 사람은 비어 있다")
    void adminReadsQuotaInPeople() throws Exception {
        finished(member, QuotaScope.SHARED, NOON, 1_500_000L);
        AllowedPerson invited = people.save(AllowedPerson.of("invited@example.com", "초대", "invited"));

        JsonNode list = json.readTree(send("GET", "/api/v1/admin/people", null, admin).body());

        JsonNode joined = byId(list, person.id()).path("dailyQuota");
        assertThat(joined.path("usedMicros").asLong()).isEqualTo(1_500_000L);
        assertThat(joined.path("limitMicros").asLong()).isEqualTo(DEFAULT_LIMIT);
        assertThat(joined.path("defaultLimit").asBoolean()).isTrue();
        assertThat(byId(list, invited.id()).path("dailyQuota").isNull()).isTrue();
    }


    @Test
    @DisplayName("관리자가 바꾼 한도는 바로 쓰이고, 0 도 정할 수 있고, 값을 비우면 기본값으로 돌아간다")
    void adminChangesLimit() throws Exception {
        JsonNode changed = json.readTree(change(person.id(), "20000000", admin).body()).path("dailyQuota");
        assertThat(changed.path("limitMicros").asLong()).isEqualTo(20_000_000L);
        assertThat(changed.path("defaultLimit").asBoolean()).isFalse();
        assertThat(quotaOf(member).limitMicros()).isEqualTo(20_000_000L);
        assertThat(quotaOf(admin).defaultLimit()).isTrue();

        assertThat(change(person.id(), "0", admin).statusCode()).isEqualTo(200);
        assertThat(quotaOf(member).limitMicros()).isZero();
        assertThat(quotaOf(member).defaultLimit()).isFalse();

        assertThat(change(person.id(), "null", admin).statusCode()).isEqualTo(200);
        assertThat(quotaOf(member).limitMicros()).isEqualTo(DEFAULT_LIMIT);
        assertThat(quotaOf(member).defaultLimit()).isTrue();
    }


    @Test
    @DisplayName("한도를 바꾸기 전에 읽어 둔 사용자를 뒤에 저장해도 바꾼 한도가 남는다")
    void staleUserSaveKeepsLimit() {
        AppUser stale = users.findById(member.id()).orElseThrow();
        quotas.changeLimit(member.id(), 1_000L);

        users.saveAndFlush(stale);

        assertThat(quotaOf(member).limitMicros()).isEqualTo(1_000L);
    }


    @Test
    @DisplayName("음수 한도, 없는 사람, 아직 들어온 적이 없는 사람은 거절하고 한도를 바꾸지 않는다")
    void rejectsInvalidChange() throws Exception {
        AllowedPerson invited = people.save(AllowedPerson.of("invited@example.com", "초대", "invited"));

        assertThat(change(person.id(), "-1", admin).statusCode()).isEqualTo(400);
        assertThat(change(invited.id(), "1000", admin).statusCode()).isEqualTo(400);
        assertThat(change(invited.id() + 1_000L, "1000", admin).statusCode()).isEqualTo(404);
        assertThat(quotaOf(member).defaultLimit()).isTrue();
    }


    @Test
    @DisplayName("MEMBER 는 사람마다의 금액을 읽지 못하고 자기 한도도 바꾸지 못한다")
    void memberIsRejected() throws Exception {
        assertThat(send("GET", "/api/v1/admin/people", null, member).statusCode()).isEqualTo(403);
        assertThat(change(person.id(), "90000000", member).statusCode()).isEqualTo(403);
        assertThat(quotaOf(member).defaultLimit()).isTrue();
    }


    private DailyQuota quotaOf(AppUser user) {
        return quotas.today(List.of(user.id())).get(user.id());
    }


    private AgentExecution finished(AppUser user, QuotaScope scope, Instant startedAt, Long micros) {
        return executions.save(builder(user, scope, startedAt)
            .status(ExecutionStatus.SUCCEEDED)
            .hermesRunId("run-" + UUID.randomUUID())
            .cost(micros == null ? ExecutionCost.unknown() : new ExecutionCost(micros, null, "USD", "models.dev@2026-12-01"))
            .build());
    }


    private static AgentExecution.Builder builder(AppUser user, QuotaScope scope, Instant startedAt) {
        return AgentExecution.builder()
            .userId(user.id())
            .agentId(1L)
            .profileName("quota-test")
            .costMode(CostMode.SUBSCRIPTION)
            .quotaScope(scope)
            .startedAt(startedAt);
    }


    /** 사용량을 다음 날 읽어도 부모가 시작한 날에 들도록 줄을 만든 시각은 다음 0시 뒤로 둔다. */
    private void subagent(AgentExecution parent, String status, Long micros) {
        Timestamp later = Timestamp.from(NEXT_MIDNIGHT.plusSeconds(60));
        jdbc.update("""
            insert into subagent_usage_job (execution_id, child_session_id, profile_name, api_base_url, status, created_at, next_attempt_at,
                expires_at, attempts, backoff_attempts, estimated_cost_micros)
            values (?, ?, 'quota-test', 'https://hermes.example.com', ?, ?, ?, ?, 0, 0, ?)
            """, parent.id(), "child-" + UUID.randomUUID(), status, later, later, later, micros);
    }


    private static JsonNode byId(JsonNode list, Long id) {
        for (JsonNode item : list) {
            if (item.path("id").asLong() == id) {
                return item;
            }
        }
        throw new AssertionError("no person " + id);
    }


    private HttpResponse<String> change(Long personId, String limitMicros, AppUser user) throws Exception {
        return send("PUT", "/api/v1/admin/people/" + personId + "/daily-quota", "{\"limitMicros\":" + limitMicros + "}", user);
    }


    private HttpResponse<String> send(String method, String path, String body, AppUser user) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .header("Authorization", "Bearer " + token(user))
            .header("Content-Type", "application/json")
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
            .build();
        return AdminHttpResponseContract.check(client.send(request, HttpResponse.BodyHandlers.ofString()));
    }


    private static String token(AppUser user) {
        return Jwts.builder()
            .subject(user.email())
            .claim("name", user.displayName())
            .issuedAt(Date.from(Instant.now()))
            .expiration(Date.from(Instant.now().plusSeconds(120)))
            .signWith(KEY)
            .compact();
    }
}
