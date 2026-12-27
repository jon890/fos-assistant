package com.bifos.assistant.admin.quality;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.question.domain.EvalDefinition;
import com.bifos.assistant.quality.question.infra.repository.EvalDefinitionStore;
import com.bifos.assistant.quality.store.infra.EvalDatabase;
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
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 평가 정의를 고치는 API 의 권한과 응답의 모양을 HTTP 로 본다. 저장의 나머지 동작은 {@code EvalDefinitionEditorTest} 가 본다. */
@BackendIntegrationTest
class EvalDefinitionApiTest {

    private static final String DEFINITIONS = "/api/v1/admin/quality/eval-definitions";
    private static final String BUNDLE = "edit-api-test";
    private static final String QUESTION = DEFINITIONS + "/" + BUNDLE + "/q";

    @LocalServerPort
    int port;

    @Autowired
    AppUserRepository users;

    @Autowired
    EvalDatabase database;

    @Autowired
    EvalDefinitionStore definitions;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    private String admin;
    private String member;


    @BeforeEach
    void setUp() throws Exception {
        users.deleteAll();
        admin = jwt(users.save(AppUser.of("admin@example.com", "관리자", 1L, UserRole.ADMIN)));
        member = jwt(users.save(AppUser.of("member@example.com", "사용자", 1L, UserRole.MEMBER)));
        assertThat(send("POST", DEFINITIONS, admin, add("BUNDLE", "{\"id\":\"" + BUNDLE + "\",\"title\":\"시험 묶음\"}")).statusCode()).isEqualTo(201);
        assertThat(send("POST", DEFINITIONS, admin, add("QUESTION", question("처음"))).statusCode()).isEqualTo(201);
    }


    @AfterEach
    void forget() {
        // 평가 DB 는 테스트가 함께 쓴다
        database.query(jdbc -> jdbc.sql("""
            delete from eval_definition_version where definition_id in (select id from eval_definition where bundle_key = :bundle)
            """).param("bundle", BUNDLE).update());
        database.query(jdbc -> jdbc.sql("delete from eval_definition where bundle_key = :bundle").param("bundle", BUNDLE).update());
    }


    @Test
    @DisplayName("고치고 되돌리면 버전마다 고친 사람과 때, 까닭이 보이고 목록이 지금 버전을 낸다")
    void savesAndRestores() throws Exception {
        assertThat(send("PUT", QUESTION, admin, save(1, question("고침"))).statusCode()).isEqualTo(200);
        assertThat(send("POST", QUESTION + "/restore", admin, "{\"version\":2,\"toVersion\":1}").statusCode()).isEqualTo(200);

        JsonNode detail = read(QUESTION);
        assertThat(detail.path("body").path("turns").path(0).path("text").asString()).isEqualTo("처음");
        assertThat(detail.path("versions").valueStream().map(version -> version.path("version").asInt() + "/" + version.path("reason").asString() + "/"
            + version.path("changedByName").asString()).toList()).containsExactly("3/RESTORE/관리자", "2/EDIT/관리자", "1/EDIT/관리자");
        assertThat(detail.path("versions").valueStream()).allSatisfy(version -> assertThat(Instant.parse(version.path("changedAt").asString())).isNotNull());
        assertThat(read(DEFINITIONS).valueStream().filter(row -> row.path("bundleKey").asString().equals(BUNDLE))
            .map(row -> row.path("questionKey").asString() + "/" + row.path("version").asInt()).toList()).containsExactly("_bundle/1", "q/3");
        assertThat(read(DEFINITIONS + "/" + BUNDLE + "/_bundle").path("definition").path("title").asString()).isEqualTo("시험 묶음");
    }


    @Test
    @DisplayName("틀린 글은 400 과 칸의 자리와 까닭, 옛 버전은 409, 없는 문항은 404 이고 저장된 글이 그대로다")
    void refusesInvalidAndStale() throws Exception {
        HttpResponse<String> invalid = send("PUT", QUESTION, admin, save(1, question(" ")));
        assertThat(invalid.statusCode()).isEqualTo(400);
        JsonNode error = json.readTree(invalid.body());
        assertThat(error.path("code").asString()).isEqualTo("EVAL_DEFINITION_INVALID");
        assertThat(error.path("reference").asString()).isEqualTo("turns[0].text");
        assertThat(error.path("reason").asString()).contains("empty turn");

        HttpResponse<String> stale = send("PUT", QUESTION, admin, save(9, question("늦음")));
        assertThat(stale.statusCode()).isEqualTo(409);
        assertThat(stale.body()).contains("EVAL_DEFINITION_CHANGED");
        assertThat(send("GET", DEFINITIONS + "/" + BUNDLE + "/none", admin, null).statusCode()).isEqualTo(404);
        assertThat(send("PUT", QUESTION, admin, "{\"body\":{}}").body()).contains("VALIDATION_FAILED");
        assertThat(read(QUESTION).path("versions").size()).isEqualTo(1);
    }


    @Test
    @DisplayName("기다리는 개발 PR 의 글을 읽고 버리면 지금 글이 그대로이고 더 기다리지 않는다")
    void discardsPending() throws Exception {
        database.query(jdbc -> jdbc.sql("update eval_definition set pending_body = :body, pending_rev = 4 where bundle_key = :bundle and question_key = 'q'")
            .param("body", question("배포")).param("bundle", BUNDLE).update());
        assertThat(read(QUESTION).path("pending").path("body").path("turns").path(0).path("text").asString()).isEqualTo("배포");

        HttpResponse<String> resolved = send("POST", QUESTION + "/pending", admin, "{\"version\":1,\"pendingRev\":4,\"action\":\"DISCARD\"}");

        assertThat(resolved.statusCode()).isEqualTo(200);
        assertThat(json.readTree(resolved.body()).path("pending").isNull()).isTrue();
        EvalDefinition stored = definitions.findAll(BUNDLE).getLast();
        assertThat(stored.appliedRev()).isEqualTo(4);
        assertThat(stored.currentVersion()).isEqualTo(1);
    }


    @Test
    @DisplayName("관리자가 아니면 읽기와 쓰기가 모두 거절되고 아무것도 바뀌지 않는다")
    void refusesMembers() throws Exception {
        List<EvalDefinition> before = definitions.findAll();

        assertThat(send("GET", DEFINITIONS, member, null).statusCode()).isEqualTo(403);
        assertThat(send("GET", QUESTION, member, null).statusCode()).isEqualTo(403);
        assertThat(send("POST", DEFINITIONS, member, add("QUESTION", question("새 글").replace("\"q\"", "\"other\""))).statusCode()).isEqualTo(403);
        assertThat(send("PUT", QUESTION, member, save(1, question("고침"))).statusCode()).isEqualTo(403);
        assertThat(send("POST", QUESTION + "/restore", member, "{\"version\":1,\"toVersion\":1}").statusCode()).isEqualTo(403);
        assertThat(send("POST", QUESTION + "/pending", member, "{\"version\":1,\"pendingRev\":1,\"action\":\"ACCEPT\"}").statusCode()).isEqualTo(403);

        assertThat(definitions.findAll()).isEqualTo(before);
    }


    private static String add(String kind, String body) {
        return "{\"kind\":\"%s\",\"bundleKey\":\"%s\",\"body\":%s}".formatted(kind, BUNDLE, body);
    }


    private static String save(int version, String body) {
        return "{\"version\":%d,\"body\":%s}".formatted(version, body);
    }


    private static String question(String text) {
        return "{\"id\":\"q\",\"tag\":\"갈래\",\"turns\":[{\"text\":\"%s\"}],\"expect\":{\"includes\":[\"답\"]}}".formatted(text);
    }


    private JsonNode read(String path) throws Exception {
        HttpResponse<String> response = send("GET", path, admin, null);
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body());
    }


    private HttpResponse<String> send(String method, String path, String bearer, String body) throws Exception {
        HttpRequest.BodyPublisher publisher = body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body);
        return AdminHttpResponseContract.check(client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .header("Authorization", "Bearer " + bearer).header("Content-Type", "application/json").method(method, publisher).build(),
            HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)));
    }


    private static String jwt(AppUser user) {
        return Jwts.builder().subject(user.email()).claim("name", user.displayName()).issuedAt(Date.from(Instant.now()))
            .expiration(Date.from(Instant.now().plusSeconds(120)))
            .signWith(Keys.hmacShaKeyFor("test-secret-test-secret-test-secret-test-secret".getBytes(StandardCharsets.UTF_8))).compact();
    }
}
