package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.orchestration.trace.domain.entity.HermesSessionBinding;
import com.bifos.assistant.orchestration.trace.infra.repository.HermesSessionBindingRepository;
import com.bifos.assistant.quality.application.dto.ModelCallNotice;
import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.infra.QualityRunRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.InternalResponseContract;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** 가짜 Hermes가 보낸 호출 신호를 실제 서명, HTTP, DB 경계로 검사한다. */
@BackendIntegrationTest
class QualityModelCallsApiTest {

    @LocalServerPort
    int port;

    @Autowired
    private AgentTokenService tokens;
    @Autowired
    private AppUserRepository users;
    @Autowired
    private QualityRunRepository rows;
    @Autowired
    private AgentExecutionRepository executions;
    @Autowired
    private HermesSessionBindingRepository bindings;
    @Autowired
    private TransactionTemplate transactions;
    @Autowired
    private EvalRuns evalRuns;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private final String profile = "quality-model-calls-" + UUID.randomUUID();
    private final Instant first = Instant.now().minusSeconds(60);
    private AppUser evaluation;
    private QualityRun run;
    private String token;


    @BeforeEach
    void prepare() {
        evaluation = users.save(AppUser.of(profile + "@quality.invalid", "평가 사용자", 1L, UserRole.MEMBER));
        transactions.executeWithoutResult(status -> users.markEvaluation(evaluation.id(), Instant.now()));
        run = rows.save(QualityRun.startEval(1L, QualityRunTrigger.ADMIN, null, 0, EvalResult.started(null, List.of()), first));
        token = tokens.issue(profile, "model-calls").rawToken();
    }


    @Test
    @DisplayName("루트와 별도 자식, 내장 자식, 후속 턴, 의미 판정을 합산하고 재전송을 한 번만 센다")
    void countsEachConfirmedResponse() throws Exception {
        String root = RunSession.newQualitySessionId(run.publicId());
        AgentExecution parent = execution(evaluation, root, first);
        String nativeChild = "child_" + UUID.randomUUID();
        Long childId = bindings.save(HermesSessionBinding.of(profile, nativeChild, parent, root, root)).id();
        transactions.executeWithoutResult(status -> bindings.recordStopOnly(childId, first.plusSeconds(6)));
        String separate = RunSession.fresh().inQualityRunOf(root).runtimeSessionId();
        execution(evaluation, separate, first);
        execution(evaluation, root, first.plusSeconds(15));
        String judge = RunSession.newQualitySessionId(run.publicId());
        execution(evaluation, judge, first.plusSeconds(30));

        notice(root, root, "root", first.plusSeconds(1), 1, null);
        notice(root, root, "root", first.plusSeconds(1), 1, null);
        notice(root, root, "root", first.plusSeconds(1), 2, null);
        notice(root, root, "root", first.plusSeconds(1), 0, 2);
        turn(root, nativeChild, "native", first.plusSeconds(2));
        turn(separate, separate, "delegated", first.plusSeconds(2));
        turn(root, root, "follow-up", first.plusSeconds(16));
        turn(judge, judge, "judge", first.plusSeconds(31));

        QualityRun finished = evalRuns.finish(run.id(), List.of(), false, true);
        assertThat(finished.modelCallCount()).isEqualTo(6);
        assertThat(finished.modelCallsComplete()).isTrue();
        assertThat(send(token, root, root, "root", first.plusSeconds(1), 1, null)).isEqualTo(404);
    }


    @Test
    @DisplayName("검증한 profile과 평가 사용자만 받아들이고 빠진 순번은 미완료로 남긴다")
    void marksGapsAndRejectsOtherScopes() throws Exception {
        String session = RunSession.newQualitySessionId(run.publicId());
        execution(evaluation, session, first);
        String other = tokens.issue(profile + "-x", "other").rawToken();
        Instant observed = first.plusSeconds(1);
        assertThat(send(other, session, session, "turn", observed, 1, null)).isEqualTo(404);

        AppUser ordinary = users.save(AppUser.of(profile + "+normal@quality.invalid", "사용자", 1L, UserRole.MEMBER));
        String ordinarySession = RunSession.newQualitySessionId(run.publicId());
        execution(ordinary, ordinarySession, first);
        assertThat(send(token, ordinarySession, ordinarySession, "turn", observed, 1, null)).isEqualTo(404);
        String unmarked = RunSession.fresh().inQualityRunOf(RunSession.newSessionId()).runtimeSessionId();
        assertThat(RunSession.qualityRunOf(unmarked)).isNull();
        assertThat(send(token, unmarked, unmarked, "turn", observed, 1, null)).isEqualTo(403);

        notice(session, session, "turn", observed, 1, null);
        notice(session, session, "turn", observed, 3, null);
        notice(session, session, "turn", observed, 0, 3);
        QualityRun finished = evalRuns.finish(run.id(), List.of(), false, true);
        assertThat(finished.modelCallCount()).isEqualTo(2);
        assertThat(finished.modelCallsComplete()).isFalse();
    }


    @Test
    @DisplayName("JSON 으로 읽을 수 없는 본문은 오류 본문이 있는 400 이고 계약과 맞는다")
    void rejectsUnreadableBodyWithErrorResponse() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + ModelCallNotice.PATH))
            .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("{")).build();
        HttpResponse<String> response = InternalResponseContract.check(client.send(request, HttpResponse.BodyHandlers.ofString()));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(json.readTree(response.body()).path("code").asString()).isNotBlank();
    }


    @Test
    @DisplayName("모델 실행이 없는 확인은 0회로 집계를 마친다")
    void countsZeroWhenNoModelRuns() {
        QualityRun finished = evalRuns.finish(run.id(), List.of(), false, true);
        assertThat(finished.modelCallCount()).isZero();
        assertThat(finished.modelCallsComplete()).isTrue();
    }


    private AgentExecution execution(AppUser user, String session, Instant started) {
        return executions.save(AgentExecution.builder()
            .userId(user.id()).profileName(profile).costMode(CostMode.SUBSCRIPTION).hermesSessionId(session)
            .hermesRunId("run_" + UUID.randomUUID()).status(ExecutionStatus.SUCCEEDED).timing(started, started.plusSeconds(8)).build());
    }


    private void turn(String root, String session, String turn, Instant observed) throws Exception {
        notice(root, session, turn, observed, 1, null);
        notice(root, session, turn, observed, 0, 1);
    }


    private void notice(String root, String session, String turn, Instant observed, int sequence, Integer expected) throws Exception {
        assertThat(send(token, root, session, turn, observed, sequence, expected)).isEqualTo(204);
    }


    private int send(String bearer, String root, String session, String turn, Instant observed, int sequence, Integer expected) throws Exception {
        long observedAt = observed.toEpochMilli();
        String turnKey = Sha256.hex(turn);
        String message = String.join("\n", "v1-quality-model-calls", root, session, turnKey, Long.toString(observedAt), Integer.toString(sequence),
            expected == null ? "" : expected.toString());
        String signature = HexFormat.of().formatHex(McpCallContext.hmac(Sha256.hex(bearer), message));
        ModelCallNotice body = new ModelCallNotice(root, session, turnKey, observedAt, sequence, expected, signature);
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + ModelCallNotice.PATH))
            .header("Authorization", "Bearer " + bearer).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
        return InternalResponseContract.check(client.send(request, HttpResponse.BodyHandlers.ofString())).statusCode();
    }
}
