package com.bifos.assistant.admin.quality;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.question.domain.EvalDefinition;
import com.bifos.assistant.quality.question.infra.repository.EvalDefinitionStore;
import com.bifos.assistant.quality.store.infra.EvalDatabase;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ServerSecretsTestSupport;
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
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 로컬 평가 결과 받기의 인증, 크기, 두 번 올리기와 관리자 화면에 보이는 모양을 HTTP 로 본다. */
@BackendIntegrationTest
class EvalImportApiTest {

    private static final String IMPORTS = "/internal/eval-imports";
    private static final String QUALITY = "/api/v1/admin/quality";
    private static final String TOKEN_PATH = QUALITY + "/eval-import-token";
    private static final String TOKEN = "first-upload-token-for-tests-0123456789";
    private static final String NEXT_TOKEN = "second-upload-token-for-tests-0123456789";

    @LocalServerPort
    int port;

    @Autowired
    AppUserRepository users;

    @Autowired
    ApplicationContext context;

    @Autowired
    EvalDatabase database;

    @Autowired
    EvalDefinitionStore definitions;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private final Instant startedAt = Instant.now().minusSeconds(600).truncatedTo(ChronoUnit.MILLIS);

    private String admin;
    private String member;


    @BeforeEach
    void setUp() throws Exception {
        users.deleteAll();
        admin = jwt(users.save(AppUser.of("admin@example.com", "관리자", 1L, UserRole.ADMIN)));
        member = jwt(users.save(AppUser.of("member@example.com", "사용자", 1L, UserRole.MEMBER)));
        assertThat(putToken(TOKEN).statusCode()).isEqualTo(200);
    }


    @AfterEach
    void forget() {
        ServerSecretsTestSupport.reset(context);
    }


    @Test
    @DisplayName("새 결과는 201, 같은 결과를 다시 올리면 200 과 같은 번호, 같은 번호의 다른 내용은 409 다")
    void uploadsOnce() throws Exception {
        UUID key = UUID.randomUUID();

        HttpResponse<String> created = send("POST", IMPORTS, TOKEN, body(key, "PASSED"));
        HttpResponse<String> again = send("POST", IMPORTS, TOKEN, body(key, "PASSED"));
        HttpResponse<String> other = send("POST", IMPORTS, TOKEN, body(key, "FAILED"));

        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(again.body()).isEqualTo(created.body());
        assertThat(other.statusCode()).isEqualTo(409);
        assertThat(other.body()).contains("QUALITY_EVAL_IMPORT_CONFLICT");
    }


    @Test
    @DisplayName("올린 결과는 실행 기록에 LOCAL 로 보이고, 합계에는 로컬도 함께 볼 때만 든다")
    void showsAsLocal() throws Exception {
        send("POST", IMPORTS, TOKEN, body(UUID.randomUUID(), "PASSED"));

        assertThat(read(QUALITY + "/evals").path("items").get(0).path("source").asString()).isEqualTo("LOCAL");
        assertThat(read(QUALITY + "/evals/overview").path("current").path("items").asInt()).isZero();
        assertThat(read(QUALITY + "/evals/overview?source=ALL").path("current").path("items").asInt()).isEqualTo(1);
        assertThat(send("GET", QUALITY + "/evals/overview?source=OTHER", admin, null).statusCode()).isEqualTo(400);
    }


    @Test
    @DisplayName("평가 DB 에 있는 문항의 로컬 결과는 문항의 글과 함께 회차마다 보이고, 앞 로컬 결과와 견주며, 문항의 버전은 비어 있다")
    void joinsStoredQuestion() throws Exception {
        String questions = QUALITY + "/eval-bundles/service-concepts/questions";
        String question = read(questions).get(0).path("question").asString();
        String first = uploaded(startedAt.minusSeconds(120), item(question, 1, "PASSED", 10), item(question, 2, "FAILED", 20));
        String second = uploaded(startedAt, item(question, 1, "PASSED", 30));

        JsonNode detail = read(questions + "/" + question);
        assertThat(detail.path("text").path("turns").size()).isPositive();
        assertThat(detail.path("results").valueStream().map(result -> result.path("runPublicId").asString() + "/" + result.path("attempt").asInt() + "/"
            + result.path("source").asString()).toList()).containsExactly(second + "/1/LOCAL", first + "/2/LOCAL", first + "/1/LOCAL");
        assertThat(read(questions).get(0).path("lastResult").isNull()).as("문항 목록의 마지막 결과는 운영 것만 본다").isTrue();

        JsonNode previous = read(QUALITY + "/evals/" + second + "/comparison").path("items").get(0).path("previous");
        assertThat(previous.path("runPublicId").asString()).isEqualTo(first);
        assertThat(previous.path("elapsedMs").asInt()).as("앞 실행의 마지막 회차다").isEqualTo(20);
        int versioned = database.query(jdbc -> jdbc.sql("select count(*) from eval_item where definition_version is not null").query(Integer.class).single());
        assertThat(versioned).as("돌린 글의 버전을 모르므로 지금 버전으로 채우지 않는다").isZero();
    }


    @Test
    @DisplayName("돌린 글의 해시를 보낸 결과는 실행과 문항의 응답에 그 버전이 있고, 모르는 글이면 버전이 비어 있다")
    void linksDefinitionVersion() throws Exception {
        EvalDefinition stored = definitions.findAll("service-concepts").stream().filter(each -> !each.question().isEmpty()).findFirst().orElseThrow();
        String question = stored.question();
        String run = uploaded(startedAt, withDefinition(item(question, 1, "PASSED", 10), stored.currentHash()),
            withDefinition(item(question, 2, "PASSED", 10), "0".repeat(64)));

        JsonNode items = read(QUALITY + "/evals/" + run).path("items");
        assertThat(items.get(0).path("definitionVersion").asInt()).isEqualTo(stored.currentVersion());
        assertThat(items.get(1).path("definitionVersion").isNull()).isTrue();
        JsonNode results = read(QUALITY + "/eval-bundles/service-concepts/questions/" + question).path("results");
        assertThat(results.get(0).path("definitionVersion").isNull()).isTrue();
        assertThat(results.get(1).path("definitionVersion").asInt()).isEqualTo(stored.currentVersion());
    }


    private String withDefinition(String item, String hash) {
        ObjectNode node = (ObjectNode)json.readTree(item);
        node.putObject("definition").put("rev", 1).put("hash", hash);
        return node.toString();
    }


    @Test
    @DisplayName("값을 바꾸면 앞 값은 바로 거절되고, 지우면 새 값도 거절된다")
    void rotatesToken() throws Exception {
        String body = body(UUID.randomUUID(), "PASSED");
        assertThat(putToken(NEXT_TOKEN).body()).contains("\"set\":true").doesNotContain(NEXT_TOKEN);

        assertThat(send("POST", IMPORTS, TOKEN, body).statusCode()).isEqualTo(401);
        assertThat(send("POST", IMPORTS, NEXT_TOKEN, body).statusCode()).isEqualTo(201);

        assertThat(send("DELETE", TOKEN_PATH, admin, null).statusCode()).isEqualTo(204);
        assertThat(send("POST", IMPORTS, NEXT_TOKEN, body).statusCode()).isEqualTo(401);
        assertThat(read(TOKEN_PATH).path("set").asBoolean()).isFalse();
    }


    @Test
    @DisplayName("올리기 값으로 결과 읽기, 평가 시작, 값 바꾸기를 부르면 거절되고, 관리자 토큰으로는 올리지 못한다")
    void tokenOnlyUploads() throws Exception {
        assertThat(send("GET", QUALITY + "/evals", TOKEN, null).statusCode()).isEqualTo(403);
        assertThat(send("POST", QUALITY + "/evals", TOKEN, "{}").statusCode()).isEqualTo(403);
        assertThat(send("GET", TOKEN_PATH, TOKEN, null).statusCode()).isEqualTo(403);
        assertThat(send("GET", IMPORTS, TOKEN, null).statusCode()).isEqualTo(403);

        assertThat(send("POST", IMPORTS, admin, body(UUID.randomUUID(), "PASSED")).statusCode()).isEqualTo(401);
        assertThat(send("GET", TOKEN_PATH, member, null).statusCode()).isEqualTo(403);
        assertThat(send("PUT", TOKEN_PATH, member, "{\"token\":\"" + NEXT_TOKEN + "\"}").statusCode()).isEqualTo(403);
    }


    @Test
    @DisplayName("올리기 값은 사용자 주소와, 다른 인증값을 스스로 확인하는 내부 주소에서도 거절된다")
    void refusedByOtherAddresses() throws Exception {
        assertThat(send("GET", "/api/v1/chat/conversations", TOKEN, null).statusCode()).isIn(401, 403);
        assertThat(send("GET", "/api/v1/tasks", TOKEN, null).statusCode()).isIn(401, 403);
        assertThat(send("GET", "/internal/ops/browser-images", TOKEN, null).statusCode()).isIn(401, 403);
        assertThat(send("GET", "/internal/ops/connector-restart", TOKEN, null).statusCode()).isIn(401, 403);
        assertThat(send("POST", "/internal/ops/deploy-intake/pause", TOKEN, "{}").statusCode()).isIn(401, 403);
        assertThat(send("POST", "/internal/connector-executions/claim", TOKEN, "{}").statusCode()).isIn(401, 403);
    }


    @Test
    @DisplayName("본문이 2MB 를 넘으면 413 이고, 인증이 틀리면 크기를 보기 전에 401 이다")
    void limitsBody() throws Exception {
        String large = "{\"padding\":\"" + "x".repeat(2 * 1024 * 1024) + "\"}";

        HttpResponse<String> refused = send("POST", IMPORTS, TOKEN, large);

        assertThat(refused.statusCode()).isEqualTo(413);
        assertThat(refused.body()).contains("QUALITY_EVAL_IMPORT_TOO_LARGE");
        assertThat(send("POST", IMPORTS, NEXT_TOKEN, "{}").statusCode()).isEqualTo(401);
    }


    @Test
    @DisplayName("인증값 없이 다른 형식의 본문을 보내도 형식보다 인증을 먼저 보아 401 이다")
    void authenticatesBeforeContentType() throws Exception {
        HttpResponse<String> refused = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + IMPORTS))
            .header("Content-Type", "text/plain").POST(HttpRequest.BodyPublishers.ofString("x")).build(), HttpResponse.BodyHandlers.ofString());

        assertThat(refused.statusCode()).isEqualTo(401);
    }


    private String body(UUID key, String status) {
        return """
            {"externalKey": "%s", "startedAt": "%s", "finishedAt": "%s", "commitSha": null, "tier": null, "plannedModel": null,
             "items": [{"bundle": "service-concepts", "question": "not-in-this-build", "attempt": 1, "status": "%s", "elapsedMs": 10}]}
            """.formatted(key, startedAt, startedAt.plusSeconds(60), status);
    }


    private String uploaded(Instant at, String... items) throws Exception {
        HttpResponse<String> created = send("POST", IMPORTS, TOKEN, """
            {"externalKey": "%s", "startedAt": "%s", "finishedAt": "%s", "tier": "MEDIUM", "items": [%s]}
            """.formatted(UUID.randomUUID(), at, at.plusSeconds(60), String.join(",", items)));
        assertThat(created.statusCode()).isEqualTo(201);
        return json.readTree(created.body()).path("publicId").asString();
    }


    private String item(String question, int attempt, String status, long elapsedMs) {
        return """
            {"bundle": "service-concepts", "question": "%s", "attempt": %d, "status": "%s", "startedAt": "%s", "elapsedMs": %d}
            """.formatted(question, attempt, status, startedAt, elapsedMs);
    }


    private HttpResponse<String> putToken(String token) throws Exception {
        return send("PUT", TOKEN_PATH, admin, "{\"token\":\"" + token + "\"}");
    }


    private JsonNode read(String path) throws Exception {
        HttpResponse<String> response = send("GET", path, admin, null);
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body());
    }


    private HttpResponse<String> send(String method, String path, String bearer, String body) throws Exception {
        HttpRequest.BodyPublisher publisher = body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body);
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("Authorization", "Bearer " + bearer)
            .header("Content-Type", "application/json").method(method, publisher).build(), HttpResponse.BodyHandlers.ofString());
    }


    private static String jwt(AppUser user) {
        return Jwts.builder().subject(user.email()).claim("name", user.displayName()).issuedAt(Date.from(Instant.now()))
            .expiration(Date.from(Instant.now().plusSeconds(120)))
            .signWith(Keys.hmacShaKeyFor("test-secret-test-secret-test-secret-test-secret".getBytes(StandardCharsets.UTF_8))).compact();
    }
}
