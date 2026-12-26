package com.bifos.assistant.admin.quality;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.testsupport.AdminHttpResponseContract;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.AgentIntroduction;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.ScenarioDefinition;
import com.bifos.assistant.quality.domain.ScenarioResult;
import com.bifos.assistant.quality.domain.ScenarioResult.StepResult;
import com.bifos.assistant.quality.domain.type.ScenarioStepStatus;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.store.infra.repository.EvalRunRows;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.shared.auth.CurrentUser;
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
 * 시나리오 관리자 API 의 권한, 응답 모양과 시작 규칙을 실제 DB 로 본다.
 *
 * <p>가짜 Hermes 의 기본 답은 실패한 실행이라 첫 시나리오는 첫 단계에서 실행 실패로 끝난다. 단계마다의 판정은 {@code ScenarioRunnerTest},
 * 재기동 복구는 {@code EvalCleanerTest} 가 본다.
 */
@BackendIntegrationTest
class ScenarioApiTest {

    private static final SecretKey KEY = Keys.hmacShaKeyFor("test-secret-test-secret-test-secret-test-secret".getBytes(StandardCharsets.UTF_8));

    private static final String RUNS = "/api/v1/admin/quality/scenario-runs";
    private static final String START = "{\"scenario\":\"follow-up-card\"}";

    @LocalServerPort
    int port;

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

    @Autowired
    TestPrimaryAgents primaries;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    private AppUser admin;
    private AppUser member;


    @BeforeEach
    void setUp() {
        EvalRunRows.clear(runs);
        agents.deleteAll();
        users.deleteAll();
        admin = users.save(AppUser.of("admin@example.com", "관리자", 1L, UserRole.ADMIN));
        member = users.save(AppUser.of("member@example.com", "사용자", 1L, UserRole.MEMBER));
    }


    @Test
    @DisplayName("MEMBER 는 시나리오 목록, 시작, 실행 목록, 상세가 모두 403 이고 다른 그룹 관리자는 상세가 404 다")
    void onlyGroupAdminsSeeRuns() throws Exception {
        QualityRun run = runs.save(scenarioRun(1L, Instant.now().plusSeconds(600), ScenarioStepStatus.PASSED));
        AppUser otherAdmin = users.save(AppUser.of("admin2@example.com", "관리자2", 2L, UserRole.ADMIN));

        assertThat(api("GET", "/api/v1/admin/quality/scenarios", member, null).statusCode()).isEqualTo(403);
        assertThat(api("POST", RUNS, member, START).statusCode()).isEqualTo(403);
        assertThat(api("GET", RUNS, member, null).statusCode()).isEqualTo(403);
        assertThat(api("GET", RUNS + "/" + run.publicId(), member, null).statusCode()).isEqualTo(403);
        HttpResponse<String> other = api("GET", RUNS + "/" + run.publicId(), otherAdmin, null);
        assertThat(other.statusCode()).isEqualTo(404);
        assertThat(other.body()).contains("QUALITY_SCENARIO_RUN_NOT_FOUND");
        assertThat(EvalRunRows.all(runs)).hasSize(1);
    }


    @Test
    @DisplayName("시나리오 목록은 정의의 단계 수와 자동 실행 여부를 보이고, 평가 사용자가 없으면 409, 모르는 시나리오는 400 이다")
    void listsAndRejectsBadStarts() throws Exception {
        JsonNode listed = json.readTree(api("GET", "/api/v1/admin/quality/scenarios", admin, null).body());
        assertThat(listed.toString()).contains("follow-up-card");

        HttpResponse<String> missing = api("POST", RUNS, admin, START);
        assertThat(missing.statusCode()).isEqualTo(409);
        assertThat(missing.body()).contains("EVALUATION_USER_MISSING");
        primaryAgentOf(evaluationUser(1L));
        HttpResponse<String> unknown = api("POST", RUNS, admin, "{\"scenario\":\"no-such\"}");
        assertThat(unknown.statusCode()).isEqualTo(400);
        assertThat(unknown.body()).contains("QUALITY_SCENARIO_UNKNOWN");
        assertThat(EvalRunRows.all(runs)).isEmpty();
    }


    @Test
    @DisplayName("시작하면 202 이고, 대화 실행이 실패하면 첫 단계가 실패하고 뒤 단계는 미실행으로 남아 실행이 실패로 끝나며 슬롯을 놓는다")
    void startsAndRecordsSteps() throws Exception {
        primaryAgentOf(evaluationUser(1L));

        HttpResponse<String> started = api("POST", RUNS, admin, START);
        backgroundTasks.awaitIdle(Duration.ofSeconds(120));

        assertThat(started.statusCode()).isEqualTo(202);
        String publicId = json.readTree(started.body()).path("publicId").asString();
        HttpResponse<String> read = api("GET", RUNS + "/" + publicId, admin, null);
        JsonNode body = json.readTree(read.body());
        assertThat(body.path("status").asString()).isEqualTo("FAILED");
        assertThat(body.path("interrupted").asBoolean()).isFalse();
        JsonNode steps = body.path("steps");
        assertThat(steps).extracting(step -> step.path("id").asString()).containsExactly("ask", "accept", "recall");
        assertThat(steps).extracting(step -> step.path("status").asString()).containsExactly("FAILED", "NOT_RUN", "NOT_RUN");
        // 가짜 Hermes 의 기본 답은 실패한 실행이다. 카드보다 먼저 실행 실패로 잡는다
        assertThat(steps.get(0).path("reason").asString()).isEqualTo("RUN_FAILED");
        assertThat(steps.get(0).path("observed").toString()).contains("run=");
        assertThat(read.body()).doesNotContain("conversationId\"").doesNotContain("cleaned");
        assertThat(EvalRunRows.all(runs)).singleElement().satisfies(run -> assertThat(run.holdsSlot()).isFalse());
        JsonNode listed = json.readTree(api("GET", RUNS, admin, null).body());
        assertThat(listed.path("items").get(0).path("publicId").asString()).isEqualTo(publicId);
    }


    @Test
    @DisplayName("같은 그룹의 도는 시나리오가 슬롯을 쥐면 200 과 그 줄이고, 같은 그룹의 도는 평가가 쥐면 시나리오도, 도는 시나리오가 쥐면 평가도 409 다")
    void runningHoldersAreReportedOrBusy() throws Exception {
        primaryAgentOf(evaluationUser(1L));
        QualityRun scenario = scenarioRun(1L, Instant.now().plusSeconds(600), ScenarioStepStatus.RUNNING);
        scenario.occupySlot();
        QualityRun held = runs.save(scenario);

        HttpResponse<String> again = api("POST", RUNS, admin, START);
        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(json.readTree(again.body()).path("publicId").asString()).isEqualTo(held.publicId().toString());
        HttpResponse<String> eval = api("POST", "/api/v1/admin/quality/evals", admin, "{\"bundles\":[\"service-concepts\"]}");
        assertThat(eval.statusCode()).isEqualTo(409);
        assertThat(eval.body()).contains("QUALITY_RUN_BUSY");

        EvalRunRows.clear(runs);
        QualityRun evalRun = QualityRun.startEval(1L, QualityRunTrigger.ADMIN, 1, EvalResult.started("MEDIUM", List.of("service-concepts")),
            Instant.now());
        evalRun.occupySlot();
        QualityRun heldEval = runs.save(evalRun);
        HttpResponse<String> busy = api("POST", RUNS, admin, START);
        assertThat(busy.statusCode()).isEqualTo(409);
        assertThat(busy.body()).contains("QUALITY_RUN_BUSY").doesNotContain(heldEval.publicId().toString());
        assertThat(EvalRunRows.all(runs)).hasSize(1);
    }


    @Test
    @DisplayName("마감이 지난 도는 시나리오가 슬롯을 쥐었으면 끊김으로 끝내고 202 로 새로 시작하며, 끊긴 실행의 상세는 끊김을 표시한다")
    void expiredScenarioIsClosed() throws Exception {
        primaryAgentOf(evaluationUser(1L));
        QualityRun stuck = scenarioRun(1L, Instant.now().minusSeconds(1), ScenarioStepStatus.RUNNING);
        stuck.occupySlot();
        QualityRun held = runs.save(stuck);

        HttpResponse<String> started = api("POST", RUNS, admin, START);
        backgroundTasks.awaitIdle(Duration.ofSeconds(120));

        assertThat(started.statusCode()).isEqualTo(202);
        JsonNode closed = json.readTree(api("GET", RUNS + "/" + held.publicId(), admin, null).body());
        assertThat(closed.path("status").asString()).isEqualTo("FAILED");
        assertThat(closed.path("interrupted").asBoolean()).isTrue();
        assertThat(closed.path("steps")).extracting(step -> step.path("status").asString()).containsExactly("INTERRUPTED", "NOT_RUN");
    }


    /** 첫 단계가 그 상태인 시나리오 줄이다. */
    private static QualityRun scenarioRun(Long groupId, Instant deadline, ScenarioStepStatus first) {
        ScenarioDefinition definition = new ScenarioDefinition("follow-up-card", "할 일 카드", 1, false, "chat", null, List.of(
            new ScenarioDefinition.Step("ask", "물어", null, null),
            new ScenarioDefinition.Step("accept", null, new ScenarioDefinition.Press("follow-up", "accept"), null)));
        QualityRun run = QualityRun.startScenario(groupId, QualityRunTrigger.ADMIN, ScenarioResult.started(definition), deadline,
            Instant.now().minusSeconds(60));
        run.recordScenario(run.scenarioResult().withStep(new StepResult("ask", "send", first, null, List.of(), List.of(), Instant.now().minusSeconds(30),
            null, 31L, null)));
        if (first != ScenarioStepStatus.RUNNING) {
            run.finish(QualityRunStatus.PASSED, Instant.now());
        }
        return run;
    }


    /** 평가 사용자의 기본 에이전트다. 평가 시작의 준비 확인이 본다. */
    private void primaryAgentOf(AppUser evaluation) {
        String code = "eval-" + UUID.randomUUID().toString().substring(0, 8);
        Agent agent = Agent.of(code, AgentIntroduction.PRIMARY_NAME, code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, evaluation.id());
        primaries.ensure(new CurrentUser(evaluation.id(), evaluation.email(), evaluation.displayName(), evaluation.groupId(), evaluation.role()),
            agents.save(agent));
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
