package com.bifos.assistant.admin.quality;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.testsupport.AdminHttpResponseContract;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.AgentIntroduction;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import org.springframework.test.util.ReflectionTestUtils;
import com.bifos.assistant.quality.store.infra.EvalDatabase;
import com.bifos.assistant.quality.store.infra.repository.EvalRunRows;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 묶음 평가 관리자 API 의 권한, 응답 모양과 시작 규칙을 본다.
 *
 * <p>문항은 검사 설정의 대역 답을 받아 대부분 규칙 미달로 끝나고 평가는 실패로 끝난다. 문항을 돌리는 흐름과 도중에 멈춘
 * 평가({@code NOT_RUN})는 {@code EvalRunnerTest} 와 가짜 Hermes e2e 가 본다.
 */
@BackendIntegrationTest
class EvalApiTest {

    private static final SecretKey KEY = Keys.hmacShaKeyFor("test-secret-test-secret-test-secret-test-secret".getBytes(StandardCharsets.UTF_8));

    private static final String EVALS = "/api/v1/admin/quality/evals";
    private static final String RECEIPTS = "/api/v1/admin/quality/eval-start-receipts";

    @LocalServerPort
    int port;

    @Autowired
    EvalDatabase evalDatabase;

    @Autowired
    AppUserRepository users;

    @Autowired
    EvalRunStore runs;

    @Autowired
    AgentRepository agents;

    @Autowired
    TrackingBackgroundTasks backgroundTasks;

    @Autowired
    TransactionTemplate transactions;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    private AppUser admin;
    private AppUser member;


    @BeforeEach
    void setUp() {
        agents.deleteAll();
        users.deleteAll();
        admin = users.save(AppUser.of("admin@example.com", "관리자", 1L, UserRole.ADMIN));
        member = users.save(AppUser.of("member@example.com", "사용자", 1L, UserRole.MEMBER));
    }


    @Test
    @DisplayName("평가 DB 에 닿지 못하면 평가 주소만 503 이고 다른 관리자 주소는 그대로 답한다")
    void evalStoreUnavailable() throws Exception {
        ReflectionTestUtils.setField(evalDatabase, "open", false);
        try {
            HttpResponse<String> refused = api("GET", EVALS, admin, null);

            assertThat(refused.statusCode()).isEqualTo(503);
            assertThat(refused.body()).contains("QUALITY_STORE_UNAVAILABLE");
            assertThat(api("GET", "/api/v1/admin/quality/eval-bundles", admin, null).statusCode()).as("문항도 평가 DB 에 있다").isEqualTo(503);
            assertThat(api("GET", "/api/v1/admin/quality/scenarios", admin, null).statusCode()).isEqualTo(200);
        } finally {
            ReflectionTestUtils.setField(evalDatabase, "open", true);
        }
    }


    @Test
    @DisplayName("MEMBER 는 묶음 목록, 평가 시작, 평가 조회를 모두 거절당한다")
    void memberIsRejected() throws Exception {
        assertThat(api("GET", "/api/v1/admin/quality/eval-bundles", member, null).statusCode()).isEqualTo(403);
        assertThat(api("POST", EVALS, member, "{}").statusCode()).isEqualTo(403);
        assertThat(api("GET", EVALS, member, null).statusCode()).isEqualTo(403);
        assertThat(EvalRunRows.all(runs)).isEmpty();
    }


    @Test
    @DisplayName("본인 대화 판정은 설정이 꺼진 설치에서 없는 경로와 같은 404 다")
    void selfJudgeIsHiddenWhenDisabled() throws Exception {
        HttpResponse<String> hidden = api("POST", "/api/v1/admin/quality/self-judge", admin,
            "{\"conversation\": \"" + UUID.randomUUID() + "\", \"expect\": {\"loginCard\": \"none\"}}");
        // 계약에 없는 경로라 계약 검사 없이 보낸다
        HttpResponse<String> unknown = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/admin/quality/no-such-path"))
            .header("Authorization", "Bearer " + token(admin)).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("{}")).build(), HttpResponse.BodyHandlers.ofString());

        assertThat(hidden.statusCode()).isEqualTo(404);
        assertThat(hidden.body()).isEqualTo(unknown.body());
    }


    @Test
    @DisplayName("묶음 목록은 서비스 개념 묶음을 문항 수와 상한과 함께 보인다")
    void listsBundles() throws Exception {
        JsonNode body = json.readTree(api("GET", "/api/v1/admin/quality/eval-bundles", admin, null).body());

        JsonNode concepts = null;
        for (JsonNode bundle : body) {
            if ("service-concepts".equals(bundle.path("id").asString())) {
                concepts = bundle;
            }
        }
        assertThat(concepts).isNotNull();
        assertThat(concepts.path("questionCount").asInt()).isPositive();
        assertThat(concepts.path("timeoutMinutes").asInt()).isEqualTo(10);
    }


    @Test
    @DisplayName("평가 사용자가 없거나 준비가 덜 되면 409, 모르는 묶음과 모르는 단계는 400 이다")
    void rejectsBadStarts() throws Exception {
        HttpResponse<String> missing = api("POST", EVALS, admin, "{}");
        assertThat(missing.statusCode()).isEqualTo(409);
        assertThat(missing.body()).contains("EVALUATION_USER_MISSING");

        AppUser evaluation = evaluationUser();
        HttpResponse<String> notReady = api("POST", EVALS, admin, "{}");
        assertThat(notReady.statusCode()).isEqualTo(409);
        assertThat(notReady.body()).contains("EVALUATION_USER_NOT_READY");

        primaryAgentOf(evaluation);
        HttpResponse<String> unknown = api("POST", EVALS, admin, "{\"bundles\":[\"no-such-bundle\"]}");
        assertThat(unknown.statusCode()).isEqualTo(400);
        assertThat(unknown.body()).contains("QUALITY_EVAL_BUNDLE_UNKNOWN");
        assertThat(api("POST", EVALS, admin, "{\"tier\":\"NO_SUCH_TIER\"}").statusCode()).isEqualTo(400);
        assertThat(EvalRunRows.all(runs)).isEmpty();
    }


    @Test
    @DisplayName("묶음을 비우면 전체를 고르고 고른 단계가 줄에 적히며, 끝난 평가는 모든 문항의 결과를 남긴다")
    void startsAllBundlesWithChosenTier() throws Exception {
        primaryAgentOf(evaluationUser());

        HttpResponse<String> started = api("POST", EVALS, admin, "{\"tier\":\"HIGH\"}");

        assertThat(started.statusCode()).isEqualTo(202);
        JsonNode body = json.readTree(started.body());
        assertThat(body.path("tier").asString()).isEqualTo("HIGH");
        assertThat(body.path("bundles").toString()).contains("service-concepts", "answer-quality");
        String publicId = body.path("publicId").asString();
        backgroundTasks.awaitIdle(Duration.ofSeconds(120));
        JsonNode read = json.readTree(api("GET", EVALS + "/" + publicId, admin, null).body());
        assertThat(read.path("status").asString()).as("검사 대역의 답으로는 묶음 기준을 넘지 못한다").isEqualTo("FAILED");
        assertThat(read.path("items").size()).as("모든 문항의 결과가 남는다").isEqualTo(read.path("itemCount").asInt());
        assertThat(read.path("items").toString()).doesNotContain("RUNNING");
        assertThat(read.path("items").toString()).doesNotContain("conversationId\"");
        JsonNode listed = json.readTree(api("GET", EVALS, admin, null).body());
        assertThat(listed.path("items").get(0).path("publicId").asString()).isEqualTo(publicId);
    }


    @Test
    @DisplayName("같은 그룹의 도는 평가가 실행 슬롯을 쥐었으면 새로 만들지 않고 200 과 그 줄을 돌려준다")
    void runningEvalIsReused() throws Exception {
        primaryAgentOf(evaluationUser());
        QualityRun held = QualityRun.startEval(1L, QualityRunTrigger.ADMIN, 1,
            EvalResult.started("MEDIUM", List.of("service-concepts")), Instant.now());
        held.occupySlot();
        QualityRun running = runs.save(held);

        HttpResponse<String> second = api("POST", EVALS, admin, "{}");

        assertThat(second.statusCode()).isEqualTo(200);
        assertThat(json.readTree(second.body()).path("publicId").asString()).isEqualTo(running.publicId().toString());
        assertThat(EvalRunRows.all(runs)).hasSize(1);
    }


    @Test
    @DisplayName("화면을 연 관리자와 현재 로그인한 관리자가 다르면 시작 전에 거절한다")
    void changedAdminCannotStartFromOldPage() throws Exception {
        AppUser other = users.save(AppUser.of("other@example.com", "다른 관리자", 1L, UserRole.ADMIN));
        UUID requestId = UUID.randomUUID();
        String payload = "{\"requestId\":\"" + requestId + "\",\"expectedAdminId\":" + admin.id() + "}";

        assertThat(api("POST", EVALS, other, payload).statusCode()).isEqualTo(403);
        assertThat(api("GET", RECEIPTS + "/" + requestId, other, null).statusCode()).isEqualTo(404);
        assertThat(EvalRunRows.all(runs)).isEmpty();
    }


    @Test
    @DisplayName("새 평가의 접수 번호는 평가가 끝난 뒤에도 같은 실행을 돌려주며 다시 시작하지 않는다")
    void startedReceiptSurvivesCompletion() throws Exception {
        primaryAgentOf(evaluationUser());
        UUID requestId = UUID.randomUUID();
        String payload = "{\"bundles\":[\"service-concepts\"],\"requestId\":\"" + requestId + "\"}";

        HttpResponse<String> first = api("POST", EVALS, admin, payload);
        assertThat(first.statusCode()).isEqualTo(202);
        String publicId = json.readTree(first.body()).path("publicId").asString();
        backgroundTasks.awaitIdle(Duration.ofSeconds(120));

        HttpResponse<String> found = api("GET", RECEIPTS + "/" + requestId, admin, null);
        assertThat(found.statusCode()).isEqualTo(200);
        assertThat(json.readTree(found.body()).path("publicId").asString()).isEqualTo(publicId);
        assertThat(json.readTree(found.body()).path("status").asString()).isNotEqualTo("RUNNING");

        HttpResponse<String> repeated = api("POST", EVALS, admin, payload);
        assertThat(repeated.statusCode()).isEqualTo(200);
        assertThat(json.readTree(repeated.body()).path("publicId").asString()).isEqualTo(publicId);
        assertThat(EvalRunRows.all(runs)).hasSize(1);
    }


    @Test
    @DisplayName("같은 시작 번호를 동시에 두 번 보내도 실행은 한 번만 열린다")
    void sameStartRequestArrivesConcurrently() throws Exception {
        primaryAgentOf(evaluationUser());
        UUID requestId = UUID.randomUUID();
        String payload = "{\"bundles\":[\"service-concepts\"],\"requestId\":\"" + requestId + "\"}";
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try (var callers = Executors.newFixedThreadPool(2)) {
            var one = callers.submit(() -> {
                ready.countDown();
                start.await();
                return api("POST", EVALS, admin, payload);
            });
            var two = callers.submit(() -> {
                ready.countDown();
                start.await();
                return api("POST", EVALS, admin, payload);
            });
            try {
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                start.countDown();
            }
            HttpResponse<String> first = one.get(30, TimeUnit.SECONDS);
            HttpResponse<String> second = two.get(30, TimeUnit.SECONDS);
            assertThat(List.of(first.statusCode(), second.statusCode())).containsExactlyInAnyOrder(202, 200);
            assertThat(json.readTree(first.body()).path("publicId").asString())
                .isEqualTo(json.readTree(second.body()).path("publicId").asString());
        }
        backgroundTasks.awaitIdle(Duration.ofSeconds(120));
        assertThat(EvalRunRows.all(runs)).hasSize(1);
    }


    @Test
    @DisplayName("이미 도는 평가의 접수 번호도 그 줄에 묶고 다른 조건이나 다른 관리자의 조회는 거절한다")
    void receiptForExistingEvaluationIsScoped() throws Exception {
        primaryAgentOf(evaluationUser());
        AppUser peer = users.save(AppUser.of("peer@example.com", "다른 관리자", 1L, UserRole.ADMIN));
        AppUser other = users.save(AppUser.of("other@example.com", "다른 그룹 관리자", 2L, UserRole.ADMIN));
        QualityRun held = QualityRun.startEval(1L, QualityRunTrigger.ADMIN, 1,
            EvalResult.started("MEDIUM", List.of("service-concepts")), Instant.now());
        held.occupySlot();
        runs.save(held);
        UUID requestId = UUID.randomUUID();
        String payload = "{\"requestId\":\"" + requestId + "\",\"tier\":\"HIGH\"}";

        HttpResponse<String> reused = api("POST", EVALS, admin, payload);
        assertThat(reused.statusCode()).isEqualTo(200);
        assertThat(json.readTree(reused.body()).path("publicId").asString()).isEqualTo(held.publicId().toString());

        held.finish(QualityRunStatus.FAILED, Instant.now());
        held.markCleaned();
        held.releaseSlot();
        runs.save(held);
        String path = RECEIPTS + "/" + requestId;
        assertThat(api("GET", path, member, null).statusCode()).isEqualTo(403);
        assertThat(api("GET", path, peer, null).statusCode()).isEqualTo(404);
        assertThat(api("GET", path, other, null).statusCode()).isEqualTo(404);
        HttpResponse<String> found = api("GET", path, admin, null);
        assertThat(found.statusCode()).isEqualTo(200);
        assertThat(json.readTree(found.body()).path("publicId").asString()).isEqualTo(held.publicId().toString());
        assertThat(api("POST", EVALS, admin, payload.replace("HIGH", "MEDIUM")).statusCode()).isEqualTo(400);
        assertThat(api("POST", EVALS, admin, payload).statusCode()).isEqualTo(200);
        assertThat(EvalRunRows.all(runs)).hasSize(1);
    }


    @Test
    @DisplayName("다른 그룹의 도는 평가가 실행 슬롯을 쥐었으면 409 QUALITY_RUN_BUSY 이고 그 줄은 응답에 없다")
    void otherGroupHolderIsBusy() throws Exception {
        AppUser otherAdmin = users.save(AppUser.of("admin2@example.com", "관리자2", 2L, UserRole.ADMIN));
        primaryAgentOf(evaluationUser(2L));
        QualityRun held = QualityRun.startEval(1L, QualityRunTrigger.ADMIN, 1,
            EvalResult.started("MEDIUM", List.of("service-concepts")), Instant.now());
        held.occupySlot();
        QualityRun running = runs.save(held);

        HttpResponse<String> busy = api("POST", EVALS, otherAdmin, "{}");

        assertThat(busy.statusCode()).isEqualTo(409);
        assertThat(busy.body()).contains("QUALITY_RUN_BUSY").doesNotContain(running.publicId().toString());
        assertThat(EvalRunRows.all(runs)).hasSize(1);
    }


    @Test
    @DisplayName("비우기를 마치지 못한 지난 줄이 슬롯을 쥐었어도 시작이 먼저 다시 비워 슬롯을 놓으면 202 로 새로 시작한다")
    void startRecleansPreviousHolder() throws Exception {
        primaryAgentOf(evaluationUser(1L));
        QualityRun previous = QualityRun.startEval(1L, QualityRunTrigger.ADMIN, 0, EvalResult.started("MEDIUM", List.of("service-concepts")),
            Instant.now().minusSeconds(120));
        previous.occupySlot();
        previous.finish(QualityRunStatus.FAILED, Instant.now().minusSeconds(60));
        Long previousId = runs.save(previous).id();

        HttpResponse<String> started = api("POST", EVALS, admin, "{\"bundles\":[\"service-concepts\"]}");
        backgroundTasks.awaitIdle(Duration.ofSeconds(120));

        assertThat(started.statusCode()).isEqualTo(202);
        QualityRun recleaned = runs.findById(previousId).orElseThrow();
        assertThat(recleaned.evalResult().cleaned()).isTrue();
        assertThat(recleaned.holdsSlot()).isFalse();
    }


    @Test
    @DisplayName("실행 마감이 지난 채 도는 같은 그룹의 평가가 슬롯을 쥐었으면 그 줄을 실패로 끝내고 202 로 새로 시작한다. 마감 전이면 200 이다")
    void expiredRunningHolderIsClosed() throws Exception {
        primaryAgentOf(evaluationUser(1L));
        QualityRun stuck = QualityRun.startEval(1L, QualityRunTrigger.ADMIN, 1, EvalResult.started("MEDIUM", List.of("service-concepts")),
            Instant.now().minusSeconds(7200));
        stuck.limitUntil(Instant.now().plusSeconds(3600));
        stuck.occupySlot();
        Long stuckId = runs.save(stuck).id();

        assertThat(api("POST", EVALS, admin, "{\"bundles\":[\"service-concepts\"]}").statusCode()).as("마감 전이면 도는 줄을 돌려준다").isEqualTo(200);
        QualityRun late = runs.findById(stuckId).orElseThrow();
        late.limitUntil(Instant.now().minusSeconds(1));
        runs.save(late);

        HttpResponse<String> started = api("POST", EVALS, admin, "{\"bundles\":[\"service-concepts\"]}");
        backgroundTasks.awaitIdle(Duration.ofSeconds(120));

        assertThat(started.statusCode()).isEqualTo(202);
        QualityRun closed = runs.findById(stuckId).orElseThrow();
        assertThat(closed.status()).isEqualTo(QualityRunStatus.FAILED);
        assertThat(closed.evalResult().isolatedAt()).isNotNull();
        assertThat(closed.holdsSlot()).isFalse();
    }


    @Test
    @DisplayName("평가 사용자의 것이 아닌 대화와 없는 평가는 404 다")
    void otherConversationIsNotFound() throws Exception {
        evaluationUser();

        assertThat(api("GET", "/api/v1/admin/quality/conversations/" + UUID.randomUUID() + "/messages", admin, null).statusCode())
            .isEqualTo(404);
        assertThat(api("GET", EVALS + "/" + UUID.randomUUID(), admin, null).statusCode()).isEqualTo(404);
    }


    /** 평가 사용자의 기본 에이전트다. 평가 시작의 준비 확인이 본다. */
    private void primaryAgentOf(AppUser evaluation) {
        String code = "eval-" + UUID.randomUUID().toString().substring(0, 8);
        Agent agent = Agent.of(code, AgentIntroduction.PRIMARY_NAME, code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, evaluation.id());
        agents.save(agent);
    }


    /** 에이전트 없는 평가 사용자 행이다. */
    private AppUser evaluationUser() {
        return evaluationUser(1L);
    }


    private AppUser evaluationUser(Long groupId) {
        AppUser saved = users.save(AppUser.of("evaluation-" + groupId + "@quality.invalid", "평가 사용자", groupId, UserRole.MEMBER));
        transactions.executeWithoutResult(status -> users.markEvaluation(saved.id(), Instant.now()));
        return users.findById(saved.id()).orElseThrow();
    }


    private HttpResponse<String> api(String method, String path, AppUser user, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .header("Authorization", "Bearer " + token(user));
        if (body == null) {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            request.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body));
        }
        return AdminHttpResponseContract.check(client.send(request.build(), HttpResponse.BodyHandlers.ofString()));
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
