package com.bifos.assistant.admin.taskknowledge;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.memory.application.MemoryTextMigration;
import com.bifos.assistant.memory.application.MemoryTexts;
import com.bifos.assistant.memory.taskknowledge.application.PlaybookExecutionReads;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookExecutionRead;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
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
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@BackendIntegrationTest
class TaskKnowledgeAdminApiTest {

    private static final String FILE = "/api/v1/admin/task-knowledge/playbooks/naver-shopping?path=references%2Faccess.md";
    private static final String RESTORE = "/api/v1/admin/task-knowledge/playbooks/naver-shopping/restore?path=references%2Faccess.md";
    private static final String USER_API = "/api/v1/task-knowledge";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int port;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MemoryTexts texts;

    @Autowired
    MemoryTextMigration migration;

    @Autowired
    PlaybookExecutionReads reads;

    private final HttpClient client = HttpClient.newHttpClient();
    private AppUser admin;
    private AppUser other;
    private AppUser member;


    @BeforeEach
    void setUp() {
        TestPlaybookData.seed(jdbc);
        admin = user("첫 관리자", 1L, UserRole.ADMIN);
        other = user("다른 그룹 관리자", 2L, UserRole.ADMIN);
        member = user("일반 사용자", 2L, UserRole.MEMBER);
    }


    @Test
    @DisplayName("다른 그룹 관리자가 고치고 되돌린 원문은 이력에 남고 모두가 읽을 수 있다")
    void editsAndRestoresWithHistory() throws Exception {
        var sites = body(call(admin, "GET", "/api/v1/admin/task-knowledge/playbooks", null), 200);
        assertThat(sites.valueStream().filter(site -> "naver-shopping".equals(site.path("site").asString())))
            .singleElement().satisfies(site -> assertThat(site.path("paths").valueStream().map(JsonNode::asString))
                .contains("PLAYBOOK.md", "references/access.md"));

        JsonNode before = body(call(admin, "GET", FILE, null), 200);
        long id = before.path("id").asLong();
        int revision = before.path("revision").asInt();
        String original = before.path("content").asString();
        String changed = original + "\r\n화면을 다시 열어 접근 순서를 확인한다.\r\n";
        Map<String, Object> patch = Map.of("expectedRevision", revision, "content", changed);
        assertThat(call(member, "GET", FILE, null).statusCode()).isEqualTo(403);
        assertThat(call(member, "PATCH", FILE, patch).statusCode()).isEqualTo(403);
        assertThat(call(member, "POST", RESTORE, Map.of("expectedRevision", revision, "restoreRevision", revision)).statusCode()).isEqualTo(403);
        assertThat(call(member, "PATCH", USER_API + "/" + id, patch).statusCode()).isEqualTo(404);
        assertThat(call(member, "DELETE", USER_API + "/" + id, null).statusCode()).isEqualTo(404);
        assertThat(call(admin, "GET", FILE.replace("references%2Faccess.md", "..%2FPLAYBOOK.md"), null).statusCode()).isEqualTo(404);

        try {
            assertThat(call(admin, "PATCH", FILE, Map.of("expectedRevision", revision, "content",
                original + "\n연락처 010-1234-5678")).statusCode()).isEqualTo(400);
            assertThat(call(admin, "PATCH", FILE, Map.of("expectedRevision", revision, "content",
                "## 다른 절 {#past-purchases}\n본문")).statusCode()).isEqualTo(400);
            assertThat(body(call(admin, "GET", FILE, null), 200).path("revision").asInt()).isEqualTo(revision);

            JsonNode saved = body(call(other, "PATCH", FILE, patch), 200);
            assertThat(saved.path("revision").asInt()).isEqualTo(revision + 1);
            assertThat(saved.path("content").asString()).isEqualTo(changed);
            JsonNode conflict = body(call(admin, "PATCH", FILE, patch), 409);
            assertThat(conflict.path("current").path("content").asString()).isEqualTo(changed);
            assertThat(conflict.path("current").path("revision").asInt()).isEqualTo(revision + 1);

            JsonNode history = body(call(member, "GET", USER_API + "/" + id + "/revisions", null), 200).get(0);
            assertThat(history.path("changedBy").asString()).isEqualTo(other.displayName());
            assertThat(history.path("changedAt").asString()).isNotBlank();
            assertThat(history.path("content").asString()).isEqualTo(original);
            JsonNode list = body(call(member, "GET", USER_API + "?site=naver-shopping", null), 200);
            assertThat(list.get(0).path("items").valueStream().filter(row -> row.path("id").asLong() == id))
                .singleElement().satisfies(item -> {
                    assertThat(item.path("shared").asBoolean()).isTrue();
                    assertThat(item.path("content").asString()).isEqualTo(changed);
                    assertThat(item.path("conversationId").isNull()).isTrue();
                });

            JsonNode restored = body(call(admin, "POST", RESTORE,
                Map.of("expectedRevision", revision + 1, "restoreRevision", revision)), 200);
            assertThat(restored.path("revision").asInt()).isEqualTo(revision + 2);
            assertThat(restored.path("content").asString()).isEqualTo(original);
            assertThat(restored.path("revisions").get(0).path("content").asString()).isEqualTo(changed);
            assertThat(restored.path("revisions").get(0).path("changedBy").asString()).isEqualTo(admin.displayName());

            assertThat(texts.sealing()).isTrue();
            migration.migrate();
            assertThat(jdbc.queryForMap("select content, data_key_id from memory where id = ?", id))
                .containsEntry("CONTENT", original).containsEntry("DATA_KEY_ID", null);
            assertThat(jdbc.queryForMap("select content, data_key_id from memory_revision where memory_id = ? and revision = ?", id, revision + 1))
                .containsEntry("CONTENT", changed).containsEntry("DATA_KEY_ID", null);

            var report = body(call(admin, "GET", "/api/v1/admin/quality/task-outcomes?connector=naver-shopping&weeks=1", null), 200);
            assertThat(report.path("connectors").get(0).path("weeks").get(0).path("playbookChangeDates").valueStream().map(JsonNode::asString))
                .contains(LocalDate.now(ZoneId.of("Asia/Seoul")).toString());
        } finally {
            jdbc.update("delete from memory_revision where memory_id = ? and revision >= ?", id, revision);
            jdbc.update("update memory set content = ?, revision = ? where id = ?", original, revision, id);
        }
    }


    @Test
    @DisplayName("평가는 구형과 DB 참조의 사이트 절을 같게 읽으며 목차와 찾을 수 없는 파일은 뺀다")
    void resolvesSectionsWithoutChangingHistoricalVersions() {
        String key = PlaybookFormat.documentKey("naver-shopping", "references/access.md");
        Long id = jdbc.queryForObject("select id from memory where document_key = ?", Long.class, key);
        String fileRef = "file:" + id + "#access@r1";
        String index = "file:" + id + "#index@r2";
        String legacy = "repo:naver-shopping#access@abcd1234";

        assertThat(reads.sections(List.of(index, legacy, fileRef, "file:999999999#access@r1")))
            .containsExactly("playbook:naver-shopping#access");
        assertThat(reads.resolve(List.of(legacy, fileRef))).extracting(PlaybookExecutionRead::version)
            .containsExactly("abcd1234", "file:" + id + "@r1");
    }


    private AppUser user(String name, Long group, UserRole role) {
        return users.save(AppUser.of("playbook-" + UUID.randomUUID() + "@example.com", name, group, role));
    }


    private HttpResponse<String> call(AppUser user, String method, String path, Map<String, Object> request) throws Exception {
        var key = Keys.hmacShaKeyFor("test-secret-test-secret-test-secret-test-secret".getBytes(StandardCharsets.UTF_8));
        String token = Jwts.builder().subject(user.email()).claim("name", user.displayName())
            .expiration(Date.from(Instant.now().plusSeconds(120))).signWith(key).compact();
        var publisher = request == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(request));
        var http = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .header("Authorization", "Bearer " + token).header("Content-Type", "application/json").method(method, publisher).build();
        return client.send(http, HttpResponse.BodyHandlers.ofString());
    }


    private static JsonNode body(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).describedAs(response.body()).isEqualTo(status);
        return JSON.readTree(response.body());
    }
}
