package com.bifos.assistant.worklog;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.worklog.application.WorkLogResults;
import com.bifos.assistant.worklog.application.WorkLogWriter;
import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import com.bifos.assistant.worklog.application.dto.WorkLogEntry;
import com.bifos.assistant.worklog.domain.entity.WorkLog;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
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
import javax.crypto.SecretKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 합성 사용자와 관리자 토큰으로 읽기 경계를 실제 HTTP에서 확인한다. */
@BackendIntegrationTest
class WorkLogQueryTest {

    private static final SecretKey KEY = Keys.hmacShaKeyFor("test-secret-test-secret-test-secret-test-secret".getBytes(StandardCharsets.UTF_8));
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    private int port;
    @Autowired
    private AppUserRepository users;
    @Autowired
    private ConversationRepository conversations;
    @Autowired
    private AgentExecutionRepository executions;
    @Autowired
    private WorkLogWriter writer;
    @Autowired
    private WorkLogResults results;
    @Autowired
    private TestClock clock;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private WebApplicationContext context;

    private final HttpClient http = HttpClient.newHttpClient();
    private AppUser owner;
    private AppUser other;
    private AppUser admin;


    @BeforeEach
    void setUp() {
        owner = user(UserRole.MEMBER);
        other = user(UserRole.MEMBER);
        admin = user(UserRole.ADMIN);
        clock.set(Instant.parse("2026-12-04T04:00:00.123456Z"));
    }


    @Test
    @DisplayName("작업 기록 목록과 전체·잘린 원문, 본문 없는 원문 404가 계약을 따른다")
    void workLogResponsesMatchContract() throws Exception {
        WorkLog full = record(owner, 12L, null, WorkLogKind.SHELL, null, null, "{}");
        WorkLog clipped = record(owner, null, null, WorkLogKind.SHELL, null, null, "가".repeat(30_000));
        var mvc = MockMvcBuilders.webAppContextSetup(context)
            .apply(springSecurity())
            .alwaysExpect(matchesContract("agent"))
            .build();
        String authorization = authorization(owner);

        mvc.perform(MockMvcRequestBuilders.get("/api/v1/work-log").header(HttpHeaders.AUTHORIZATION, authorization))
            .andExpect(status().isOk());
        for (WorkLog line : new WorkLog[] {full, clipped}) {
            mvc.perform(MockMvcRequestBuilders.get("/api/v1/work-log/{publicId}/raw", line.publicId())
                .header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isOk());
        }
        mvc.perform(MockMvcRequestBuilders.get("/api/v1/work-log/{publicId}/raw", UUID.randomUUID())
            .header(HttpHeaders.AUTHORIZATION, authorization))
            .andExpect(status().isNotFound())
            .andExpect(content().string(""));
    }


    @Test
    @DisplayName("같은 시각은 저장 순서의 역순이고 종류와 에이전트 조건을 함께 고른다")
    void pagesAndFiltersOwnRows() throws Exception {
        WorkLog first = record(owner, 12L, "처음 이름", WorkLogKind.SHELL, null, null, "{}");
        WorkLog second = record(owner, 18L, "다른 에이전트", WorkLogKind.SHELL, null, null, "{}");
        WorkLog third = record(owner, 12L, "나중 이름", WorkLogKind.WRITE, null, null, "{}");
        WorkLog foreign = record(other, 99L, "다른 사용자의 에이전트", WorkLogKind.SECRET, null, null, null);
        clock.set(clock.instant().minusSeconds(1));
        WorkLog older = record(owner, null, null, WorkLogKind.SECRET, null, null, null);

        JsonNode page = page(owner, "?limit=2&userId=" + other.id());
        assertThat(page.path("items")).extracting(row -> row.path("publicId").asString())
            .containsExactly(third.publicId().toString(), second.publicId().toString());
        assertThat(page.path("agents")).extracting(agent -> agent.path("name").asString()).containsExactly("나중 이름", "다른 에이전트");
        assertThat(page.path("nextCursor").asString()).isEqualTo(second.publicId().toString());
        assertThat(page(owner, "?limit=2&cursor=" + page.path("nextCursor").asString()).path("items"))
            .extracting(row -> row.path("publicId").asString()).containsExactly(first.publicId().toString(), older.publicId().toString());
        assertThat(page(owner, "?limit=2&cursor=" + foreign.publicId()).path("items")).isEmpty();
        assertThat(page(owner, "?agentId=12&kind=SHELL").path("items"))
            .extracting(row -> row.path("publicId").asString()).containsExactly(first.publicId().toString());
        assertThat(get(owner, "?limit=101").statusCode()).isEqualTo(400);
        assertThat(get(owner, "?cursor=broken").statusCode()).isEqualTo(400);
    }


    @Test
    @DisplayName("관리자도 남의 원문은 없는 번호와 같은 404를 받고 원문은 따로 펼친다")
    void opensRawOnlyForOwner() throws Exception {
        WorkLog line = record(owner, null, null, WorkLogKind.SHELL, null, null, "{\"command\":\"synthetic-raw\"}");
        WorkLog secret = record(owner, null, null, WorkLogKind.SECRET, null, null, null);
        WorkLog longLine = record(owner, null, null, WorkLogKind.SHELL, null, null, "가".repeat(30_000));
        WorkLog ownAdminLine = record(admin, null, null, WorkLogKind.SECRET, null, null, null);

        String rawPath = "/" + line.publicId() + "/raw";
        HttpResponse<String> opened = get(owner, rawPath);
        assertThat(opened.statusCode()).isEqualTo(200);
        assertThat(opened.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(JSON.readTree(opened.body()).path("text").asString()).contains("synthetic-raw");
        assertThat(get(owner, "").body()).doesNotContain("synthetic-raw", "rawSealed", "rawKeyId", "sourceKey");
        assertThat(get(null, rawPath).statusCode()).isEqualTo(403);

        for (AppUser requester : new AppUser[] {other, admin}) {
            HttpResponse<String> rejected = get(requester, rawPath);
            HttpResponse<String> missing = get(requester, "/" + UUID.randomUUID() + "/raw");
            assertThat(rejected.statusCode()).isEqualTo(404).isEqualTo(missing.statusCode());
            assertThat(rejected.body()).isEqualTo(missing.body());
        }
        assertThat(page(other, "").path("items")).isEmpty();
        assertThat(page(admin, "").path("items")).extracting(row -> row.path("publicId").asString())
            .containsExactly(ownAdminLine.publicId().toString());
        assertThat(get(owner, "/" + secret.publicId() + "/raw").statusCode()).isEqualTo(404);
        JsonNode clipped = JSON.readTree(get(owner, "/" + longLine.publicId() + "/raw").body());
        assertThat(clipped.path("head").asString()).hasSize(65_536 / 3);
        assertThat(clipped.path("bytes").asLong()).isEqualTo(90_000);
        assertThat(clipped.path("sha256").asString()).hasSize(64);
    }


    @Test
    @DisplayName("대화와 실행이 있으면 링크가 있고 대화를 지우고 정리하면 요약만 남는다")
    void keepsSummaryAfterErasure() throws Exception {
        Conversation conversation = conversations.save(Conversation.startedBy(owner.id(), "대화", null, clock.instant()));
        AgentExecution execution = execution(conversation.id());
        AgentExecution background = execution(null);
        WorkLog linked = record(owner, 12L, "비서", WorkLogKind.SHELL, conversation.publicId(), execution.id(), "{}");
        WorkLog unlinked = record(owner, 12L, "비서", WorkLogKind.SHELL, null, background.id(), "{}");
        results.settle(linked.id(), WorkLogResult.DONE);

        JsonNode before = page(owner, "").path("items");
        assertThat(before.get(0).path("publicId").asString()).isEqualTo(unlinked.publicId().toString());
        assertThat(before.get(0).path("executionId").asLong()).isEqualTo(background.id());
        assertThat(before.get(0).path("deletedConversation").asBoolean()).isFalse();
        assertThat(before.get(1).path("conversationPublicId").asString()).isEqualTo(conversation.publicId().toString());
        assertThat(before.get(1).path("executionId").asLong()).isEqualTo(execution.id());
        assertThat(before.get(1).path("hasRaw").asBoolean()).isTrue();

        jdbc.update("UPDATE conversation SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", conversation.id());
        assertThat(page(owner, "").path("items").get(1).path("deletedConversation").asBoolean()).isTrue();
        assertThat(results.eraseConversation(conversation.publicId())).isEqualTo(1);
        JsonNode after = page(owner, "").path("items").get(1);
        assertThat(after.path("conversationPublicId").isNull()).isTrue();
        assertThat(after.path("executionId").isNull()).isTrue();
        assertThat(after.path("rawErased").asBoolean()).isTrue();
        assertThat(after.path("hasRaw").asBoolean()).isFalse();
        assertThat(after.path("summary").asString()).isEqualTo("명령을 실행했다");
        assertThat(after.path("result").asString()).isEqualTo("DONE");
        assertThat(get(owner, "/" + linked.publicId() + "/raw").statusCode()).isEqualTo(404);
    }


    @Test
    @DisplayName("실행 기록만 없거나 다른 사용자의 대화를 가리킬 때 지운 대화로 표시하지 않는다")
    void distinguishesDeletedConversationsFromUnavailableLinks() throws Exception {
        Conversation active = conversations.save(Conversation.startedBy(owner.id(), "남아 있는 대화", null, clock.instant()));
        Conversation foreign = conversations.save(Conversation.startedBy(other.id(), "다른 사용자의 대화", null, clock.instant()));
        record(owner, 12L, "비서", WorkLogKind.SHELL, foreign.publicId(), null, null);
        record(owner, 12L, "비서", WorkLogKind.SHELL, active.publicId(), Long.MAX_VALUE, null);

        JsonNode items = page(owner, "").path("items");
        assertThat(items.get(0).path("conversationPublicId").asString()).isEqualTo(active.publicId().toString());
        assertThat(items.get(0).path("executionId").isNull()).isTrue();
        assertThat(items.get(0).path("deletedConversation").asBoolean()).isFalse();
        assertThat(items.get(1).path("conversationPublicId").isNull()).isTrue();
        assertThat(items.get(1).path("deletedConversation").asBoolean()).isFalse();
    }


    private AgentExecution execution(Long conversationId) {
        return executions.save(AgentExecution.builder().userId(owner.id()).conversationId(conversationId)
            .agentId(12L).profileName("work-log-query").costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED).startedAt(clock.instant()).build());
    }


    private WorkLog record(AppUser user, Long agentId, String name, WorkLogKind kind, UUID conversation, Long execution, String raw) {
        return writer.record(new WorkLogEntry(new WorkLogContext(user.id(), agentId, name, conversation, execution),
            kind, "실행 공간", "명령을 실행했다", UUID.randomUUID().toString(), raw));
    }


    private AppUser user(UserRole role) {
        return users.save(AppUser.of("work-log-query-" + UUID.randomUUID() + "@example.com", "테스트 사용자", 1L, role));
    }


    private JsonNode page(AppUser user, String suffix) throws Exception {
        HttpResponse<String> response = get(user, suffix);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }


    private HttpResponse<String> get(AppUser user, String suffix) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/work-log" + suffix));
        if (user != null) {
            request.header(HttpHeaders.AUTHORIZATION, authorization(user));
        }
        return http.send(request.GET().build(), HttpResponse.BodyHandlers.ofString());
    }


    private String authorization(AppUser user) {
        String jwt = Jwts.builder().subject(user.email()).expiration(Date.from(Instant.now().plusSeconds(60))).signWith(KEY).compact();
        return "Bearer " + jwt;
    }
}
