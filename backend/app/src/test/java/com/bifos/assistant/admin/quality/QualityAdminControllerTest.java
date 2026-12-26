package com.bifos.assistant.admin.quality;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;

import com.bifos.assistant.testsupport.AdminHttpResponseContract;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient.ToolsetCatalogEntry;
import com.bifos.assistant.hermes.infra.HermesProfileKeyStore;
import com.bifos.assistant.agent.application.HermesProfileProvisioner;
import com.bifos.assistant.user.infra.AllowedPersonRepository;
import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemUsage;
import com.bifos.assistant.quality.domain.EvalResult.PinnedModel;
import com.bifos.assistant.quality.domain.EvalResult.ServedModel;
import com.bifos.assistant.quality.domain.EvalResult.TurnTrace;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.EvalTurnState;
import com.bifos.assistant.quality.domain.type.EvalTurnStep;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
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
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 평가 전용 사용자 관리자 API 의 권한과 응답, 관리자 사용자 목록의 「평가용」 표시, 다른 사용자에게 숨는지를 본다. */
@BackendIntegrationTest
class QualityAdminControllerTest {

    private static final SecretKey KEY = Keys.hmacShaKeyFor("test-secret-test-secret-test-secret-test-secret".getBytes(StandardCharsets.UTF_8));

    private static final String PROFILE = "eval-check";

    private static final String QUALITY = "/api/v1/admin/quality";

    private static final String PATH = "/api/v1/admin/quality/evaluation-user";

    @LocalServerPort
    int port;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    AllowedPersonRepository people;

    @Autowired
    HermesProfileProvisioner profiles;

    @Autowired
    HermesToolsetClient toolsets;

    @Autowired
    HermesProfileKeyStore keyStore;

    @Autowired
    TrackingBackgroundTasks backgroundTasks;

    @Autowired
    EvalRunStore runs;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    /** 대역이 기억하는 profile 마다 켜진 도구다. 실행 공간 쓰기만 그림·사진 도구를 켠다. */
    private final Map<String, List<String>> enabled = new ConcurrentHashMap<>();

    private AppUser admin;
    private AppUser member;


    @BeforeEach
    void setUp() {
        EvalRunRows.clear(runs);
        agents.deleteAll();
        users.deleteAll();
        people.deleteAll();
        doNothing().when(profiles).provision(any());
        when(toolsets.readCatalog()).thenReturn(List.of(
            new ToolsetCatalogEntry("web", "웹", ""),
            new ToolsetCatalogEntry("terminal", "셸", ""),
            new ToolsetCatalogEntry("file", "파일", ""),
            new ToolsetCatalogEntry("code_execution", "코드 실행", ""),
            new ToolsetCatalogEntry("image_gen", "그림 만들기", ""),
            new ToolsetCatalogEntry("vision", "사진 보기", ""),
            new ToolsetCatalogEntry("todo", "할 일", ""),
            new ToolsetCatalogEntry("clarify", "되묻기", ""),
            new ToolsetCatalogEntry("skills", "스킬", ""),
            new ToolsetCatalogEntry("delegation", "맡기기", ""),
            new ToolsetCatalogEntry("video_gen", "동영상 만들기", "")));
        when(toolsets.readEnabled(anyString(), anyString()))
            .thenAnswer(invocation -> enabled.getOrDefault(invocation.<String>getArgument(1), List.of("web")));
        // 실제 대시보드처럼 목록을 통째로 바꾼다. 나중에 쓴 쪽이 이긴다.
        doAnswer(invocation -> {
            enabled.put(invocation.getArgument(0), List.copyOf(invocation.<List<String>>getArgument(1)));
            return null;
        }).when(toolsets).writeApiServerInSandbox(anyString(), anyList(), any());
        admin = users.save(AppUser.of("admin@example.com", "관리자", 1L, UserRole.ADMIN));
        member = users.save(AppUser.of("member@example.com", "사용자", 1L, UserRole.MEMBER));
    }


    @AfterEach
    void tearDown() {
        agents.findAll().stream().map(Agent::hermesProfile).filter(profile -> !PROFILE.equals(profile)).forEach(keyStore::delete);
    }


    @Test
    @DisplayName("MEMBER 는 준비와 상태 읽기를 모두 거절당한다")
    void memberIsRejected() throws Exception {
        assertThat(api("GET", PATH, token(member), null).statusCode()).isEqualTo(403);
        assertThat(api("POST", PATH, token(member), "{\"hermesProfile\":\"" + PROFILE + "\"}").statusCode()).isEqualTo(403);
        assertThat(users.findFirstByGroupIdAndEvaluationTrueOrderByIdAsc(1L)).isEmpty();
    }


    @Test
    @DisplayName("관리자가 준비하면 준비됨이고 두 번 불러도 같은 평가 사용자다")
    void adminPreparesOnce() throws Exception {
        JsonNode first = json.readTree(api("POST", PATH, token(admin), "{\"hermesProfile\":\"" + PROFILE + "\"}").body());
        // 처음 준비한 직후에는 기본 도구 켜기가 요청 밖에서 돈다.
        backgroundTasks.awaitIdle(Duration.ofSeconds(20));
        JsonNode second = json.readTree(api("POST", PATH, token(admin), "{\"hermesProfile\":\"" + PROFILE + "\"}").body());

        assertThat(first.path("hermesProfile").asString()).isEqualTo(PROFILE);
        assertThat(second.path("ready").asBoolean()).isTrue();
        assertThat(users.findAll()).filteredOn(AppUser::evaluation).hasSize(1);
        JsonNode status = json.readTree(api("GET", PATH, token(admin), null).body());
        assertThat(status.path("missing").isEmpty()).isTrue();
    }


    @Test
    @DisplayName("profile 이름이 비면 400 이다")
    void blankProfileIsRejected() throws Exception {
        assertThat(api("POST", PATH, token(admin), "{\"hermesProfile\":\"\"}").statusCode()).isEqualTo(400);
    }


    @Test
    @DisplayName("관리자 사용자 목록이 평가 사용자를 평가용으로 표시한다")
    void peopleListMarksEvaluation() throws Exception {
        api("POST", PATH, token(admin), "{\"hermesProfile\":\"" + PROFILE + "\"}");

        JsonNode listed = json.readTree(api("GET", "/api/v1/admin/people", token(admin), null).body());

        List<Boolean> marks = new ArrayList<>();
        for (JsonNode entry : listed) {
            if (entry.path("email").asString().equals("evaluation@quality.invalid")) {
                marks.add(entry.path("evaluation").asBoolean());
            }
        }
        assertThat(marks).containsExactly(true);
    }


    @Test
    @DisplayName("다른 사용자의 에이전트 목록에 평가 사용자의 에이전트가 없고, 평가 사용자 토큰은 일반 API 를 쓰되 관리자 API 는 403 이다")
    void evaluationUserIsHiddenButActsLikeMember() throws Exception {
        api("POST", PATH, token(admin), "{\"hermesProfile\":\"" + PROFILE + "\"}");
        AppUser evaluation = users.findFirstByGroupIdAndEvaluationTrueOrderByIdAsc(1L).orElseThrow();
        List<String> evaluationCodes = agents.findAll().stream()
            .filter(agent -> evaluation.id().equals(agent.ownerUserId()))
            .map(Agent::code)
            .toList();

        JsonNode visible = json.readTree(api("GET", "/api/v1/agents", token(member), null).body());

        assertThat(evaluationCodes).hasSize(2);
        assertThat(visible.toString()).doesNotContain(evaluationCodes.toArray(String[]::new));
        assertThat(api("GET", "/api/v1/agents", token(evaluation), null).statusCode()).isEqualTo(200);
        assertThat(api("GET", "/api/v1/admin/people", token(evaluation), null).statusCode()).isEqualTo(403);
    }


    @Test
    @DisplayName("같은 묶음 평가끼리 응답 시간 비교는 MEMBER 에게 거절되고 관리자에게는 목록으로 온다")
    void evalResponseTimesAreAdminOnly() throws Exception {
        String path = "/api/v1/admin/quality/eval-bundles/service-concepts/response-times";

        assertThat(api("GET", path, token(member), null).statusCode()).isEqualTo(403);
        HttpResponse<String> response = api("GET", path, token(admin), null);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json.readTree(response.body()).isArray()).isTrue();
    }


    @Test
    @DisplayName("평가를 모아 읽는 네 경로는 관리자가 아니면 403 이다")
    void evalReadsAreAdminOnly() throws Exception {
        QualityRun run = saveEval(1L, 1);

        for (String path : List.of("/evals/overview", "/evals/" + run.publicId() + "/comparison", "/eval-bundles/service-concepts/questions",
            "/eval-bundles/demo/questions/q")) {
            assertThat(api("GET", QUALITY + path, token(member), null).statusCode()).as(path).isEqualTo(403);
            assertThat(api("GET", QUALITY + path, token(admin), null).statusCode()).as(path).isEqualTo(200);
        }
    }


    @Test
    @DisplayName("다른 그룹의 평가는 견줄 때 404 이고 모아 셀 때도 들지 않는다")
    void otherGroupEvalIsHidden() throws Exception {
        QualityRun other = saveEval(2L, 1);

        assertThat(api("GET", QUALITY + "/evals/" + other.publicId() + "/comparison", token(admin), null).statusCode()).isEqualTo(404);
        assertThat(api("GET", QUALITY + "/eval-bundles/demo/questions/q", token(admin), null).statusCode()).isEqualTo(404);
        JsonNode overview = json.readTree(api("GET", QUALITY + "/evals/overview", token(admin), null).body());
        assertThat(overview.path("current").path("items").asInt()).isZero();
        assertThat(overview.path("running").isNull()).isTrue();
    }


    @Test
    @DisplayName("days 가 0 이나 91 이면 400 이고 1 과 90 은 받는다")
    void rejectsDaysOutsideRange() throws Exception {
        saveEval(1L, 0);

        for (String path : List.of("/evals/overview", "/eval-bundles/demo/questions/q")) {
            for (int days : List.of(0, 91)) {
                HttpResponse<String> rejected = api("GET", QUALITY + path + "?days=" + days, token(admin), null);
                assertThat(rejected.statusCode()).as(path + " " + days).isEqualTo(400);
                assertThat(rejected.body()).contains("VALIDATION_FAILED");
            }
            for (int days : List.of(1, 90)) {
                assertThat(api("GET", QUALITY + path + "?days=" + days, token(admin), null).statusCode()).as(path + " " + days).isEqualTo(200);
            }
        }
    }


    @Test
    @DisplayName("저장된 평가에서 막힌 문항, 앞 기간, 앞 결과, 문항의 결과와 멈춘 차례, 까닭을 읽는다")
    void readsStoredEvals() throws Exception {
        saveEval(1L, 20);
        QualityRun earlier = saveEval(1L, 2);
        QualityRun last = saveEval(1L, 1);

        JsonNode overview = json.readTree(api("GET", QUALITY + "/evals/overview", token(admin), null).body());
        JsonNode comparison = json.readTree(api("GET", QUALITY + "/evals/" + last.publicId() + "/comparison", token(admin), null).body());
        JsonNode question = json.readTree(api("GET", QUALITY + "/eval-bundles/demo/questions/q", token(admin), null).body());
        JsonNode item = json.readTree(api("GET", QUALITY + "/evals/" + last.publicId(), token(admin), null).body()).path("items").get(0);

        assertThat(overview.path("stuck").get(0).path("streak").asInt()).isEqualTo(2);
        assertThat(overview.path("stuck").get(0).path("lastStoppedTurn").asInt()).isEqualTo(1);
        assertThat(overview.path("previous").path("items").asInt()).isEqualTo(1);
        assertThat(overview.path("models").get(0).path("mismatched").asInt()).isEqualTo(2);
        assertThat(comparison.path("items").get(0).path("previous").path("runPublicId").asString()).isEqualTo(earlier.publicId().toString());
        assertThat(question.path("results").size()).isEqualTo(3);
        assertThat(question.path("results").get(0).path("runPublicId").asString()).isEqualTo(last.publicId().toString());
        assertThat(question.path("results").get(0).path("stoppedTurn").asInt()).isEqualTo(1);
        assertThat(item.path("cause").asString()).isEqualTo("ENVIRONMENT");
        assertThat(item.path("turns").get(0).path("state").asString()).isEqualTo("STOPPED");
    }


    @Test
    @DisplayName("묶음 파일의 문항 글을 읽고, 모르는 묶음은 400, 없는 문항은 404 다")
    void readsBundleQuestions() throws Exception {
        String base = QUALITY + "/eval-bundles/service-concepts/questions";
        JsonNode listed = json.readTree(api("GET", base, token(admin), null).body());
        JsonNode question = json.readTree(api("GET", base + "/" + listed.get(0).path("question").asString(), token(admin), null).body());

        assertThat(listed.get(0).path("lastResult").isNull()).isTrue();
        assertThat(question.path("text").path("turns").get(0).path("text").asString()).isNotBlank();
        assertThat(question.path("text").path("expect").isEmpty()).isFalse();
        assertThat(api("GET", QUALITY + "/eval-bundles/no-such-bundle/questions", token(admin), null).statusCode()).isEqualTo(400);
        assertThat(api("GET", base + "/no-such-question", token(admin), null).statusCode()).isEqualTo(404);
    }


    /** 묶음 파일에 없는 문항 하나가 다른 모델의 답으로 실패한 끝난 평가다. */
    private QualityRun saveEval(Long groupId, int daysAgo) {
        Instant startedAt = Instant.now().minus(Duration.ofDays(daysAgo));
        ItemUsage usage = new ItemUsage(1, 0, 100, 10, 5L, "USD", List.of(new ServedModel("provider-b", "model-b", null)), List.of());
        ItemResult item = new ItemResult("demo", "q", EvalItemStatus.FAILED, "MODEL_MISMATCH", List.of(), 1000, startedAt, null, null, List.of(),
            false, List.of(), null, "tag", usage)
                .withTurns(List.of(new TurnTrace(1, startedAt, 1000L, EvalTurnState.STOPPED, EvalTurnStep.ANSWER)));
        QualityRun run = QualityRun.startEval(groupId, QualityRunTrigger.ADMIN, 1,
            new EvalResult(null, List.of(), List.of(item), true, null, new PinnedModel("provider-a", "model-a", null)), startedAt);
        run.finish(QualityRunStatus.FAILED, Instant.now());
        return runs.save(run);
    }


    private HttpResponse<String> api(String method, String path, String token, String body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .header("Authorization", "Bearer " + token);
        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body));
        }
        return AdminHttpResponseContract.check(client.send(builder.build(), HttpResponse.BodyHandlers.ofString()));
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
