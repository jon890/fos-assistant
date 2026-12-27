package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.orchestration.trace.domain.entity.HermesSessionBinding;
import com.bifos.assistant.orchestration.trace.infra.repository.HermesSessionBindingRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.InternalResponseContract;
import com.bifos.assistant.usage.execution.application.ModelRoundTrips;
import com.bifos.assistant.usage.execution.application.dto.ModelRoundTrip;
import com.bifos.assistant.usage.execution.application.dto.ModelSessionTrace;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.ModelCallExtras;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 실제 HTTP 경계에서 plugin 의 모델 왕복이 서명 확인, 실행 붙이기, 중복 제거를 거쳐 실행 사건 줄로 남고 session 별 완전성이 판정되는지 본다
 * (응답 시간 추이 스펙 REQ9, 설계 「PR2에서 모델 왕복을 보낸다」).
 *
 * <p>서명은 운영 코드가 아니라 이 테스트가 {@code hermes/plugins/fos-ctx/README.md} 의 「모델 왕복을 보낸다」 표대로 따로 계산한다.
 */
@BackendIntegrationTest
class ModelTraceEndpointTest {
    private static final String PATH = "/internal/hermes/model-trace";
    private static final String PROFILE = "model-trace-main";
    private static final String OTHER_PROFILE = "model-trace-other";
    private static final List<String> SIGNED = List.of("kind", "root_session_id", "session_id", "turn_id", "request_id",
        "sequence", "started_at", "ended_at", "duration_ms", "input_tokens", "output_tokens", "cache_read_tokens",
        "reasoning_tokens", "cache_write_tokens", "describe_calls", "expected");
    /** {@code hermes/plugins/fos-ctx/tests/test_model_calls.py} 의 확인 값과 같다. */
    static final String VECTOR_KEY = "2ce07fe9da9032a6ba2d14ea44adf290f530110a4b5d2ed67bb72384342abf8b";
    static final String VECTOR_SIG = "7e58dafa1750ee8d8083f262b6334d0422ec68d26cfb12d92ccd5749905cb3ce";

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository events;

    @Autowired
    HermesSessionBindingRepository bindings;

    @Autowired
    ModelRoundTrips roundTrips;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private String token;
    private String otherToken;
    private AppUser owner;
    private Agent agent;
    private Instant now;


    @BeforeEach
    void setUp() {
        for (String profile : List.of(PROFILE, OTHER_PROFILE)) {
            jdbc.update("DELETE FROM execution_event WHERE execution_id IN (SELECT id FROM agent_execution WHERE profile_name = ?)", profile);
            McpCallSigner.clearRuns(jdbc, List.of(profile));
            jdbc.update("DELETE FROM agent WHERE hermes_profile = ?", profile);
            jdbc.update("DELETE FROM agent_token WHERE profile_name = ?", profile);
        }
        jdbc.update("DELETE FROM app_user WHERE email = ?", "model-trace-owner@example.com");
        owner = users.save(AppUser.of("model-trace-owner@example.com", "주인", 1L, UserRole.MEMBER));
        agent = agents.save(Agent.of(
            "bifos-" + UUID.randomUUID(),
            "메인 에이전트",
            PROFILE,
            "http://localhost",
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            owner.id()));
        token = tokens.issue(PROFILE, "main").rawToken();
        otherToken = tokens.issue(OTHER_PROFILE, "main").rawToken();
        now = Instant.now();
    }


    @Test
    @DisplayName("서명 확인 값이 fos-ctx 테스트와 같다")
    void signatureMatchesPluginVector() {
        String message = String.join("\n", "v1-model-trace", "model_call", "fos-root-1", "fos-session-1", "a".repeat(64),
            "b".repeat(64), "2", "1765000000000", "1765000001500", "1500", "1200", "80", "0", "30", "0", "1", "");
        assertThat(hmac(VECTOR_KEY, message)).isEqualTo(VECTOR_SIG);
    }


    @Test
    @DisplayName("도구 세 번 뒤 답한 턴의 왕복 넷이 역순과 중복으로 와도 한 번씩 남고 루트 session 이 완전하다")
    void fourRoundTripsArriveOutOfOrderAndTwice() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        AgentExecution run = running(root, now.minusSeconds(30));
        List<ObjectNode> records = new ArrayList<>();
        for (int sequence = 4; sequence >= 1; sequence--) {
            records.add(call(token, root, root, "turn-1", "req-" + sequence, sequence, now.minusSeconds(20 - sequence), 5L));
        }
        records.add(end(token, root, root, "turn-1", 4, now.minusSeconds(19)));

        HttpResponse<String> first = send(token, batch(records));
        HttpResponse<String> again = send(token, batch(records.subList(1, 3)));

        assertThat(first.statusCode()).isEqualTo(202);
        assertThat(json.readTree(first.body()).path("accepted").asInt()).isEqualTo(5);
        assertThat(json.readTree(again.body()).path("accepted").asInt()).isZero();
        List<ModelSessionTrace> sessions = roundTrips.sessions(run.id());
        assertThat(sessions).hasSize(1);
        ModelSessionTrace session = sessions.get(0);
        assertThat(session.sessionId()).isEqualTo(root);
        assertThat(session.child()).isFalse();
        assertThat(session.complete()).isTrue();
        assertThat(session.expected()).isEqualTo(4);
        assertThat(session.calls()).extracting(ModelRoundTrip::sequence).containsExactly(1, 2, 3, 4);
        ModelRoundTrip trip = session.calls().get(0);
        assertThat(trip.durationMs()).isEqualTo(1_500L);
        assertThat(trip.inputTokens()).isEqualTo(1_200L);
        assertThat(trip.outputTokens()).isEqualTo(80L);
        assertThat(trip.cacheReadTokens()).isEqualTo(5L);
        assertThat(trip.extras()).isEqualTo(new ModelCallExtras(30L, null, 2));
        assertThat(session.calls().get(1).extras().describeCalls()).isZero();
        assertThat(trip.receivedAt()).isNotNull();
    }


    @Test
    @DisplayName("모델 왕복 줄은 음수 번호를 써서 실행 중에 와도 실시간 사건의 다음 번호를 막지 않고 작업 과정 조회에 나오지 않는다")
    void roundTripsKeepClearOfLiveEventsAndTreeReads() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        AgentExecution run = running(root, now.minusSeconds(30));

        send(token, batch(List.of(call(token, root, root, "turn-1", "req-1", 1, now.minusSeconds(10), 0L),
            end(token, root, root, "turn-1", 1, now.minusSeconds(10)))));
        ExecutionEvent live = events.save(ExecutionEvent.builder()
            .executionId(run.id())
            .sequence(1)
            .eventType(ExecutionEventType.TOOL_STARTED)
            .toolName("terminal")
            .occurredAt(Instant.now())
            .build());

        assertThat(events.findModelTrace(run.id())).extracting(ExecutionEvent::sequence).containsExactly(-1, -2);
        assertThat(events.findByExecutionIdInOrderByExecutionIdAscSequenceAsc(List.of(run.id())))
            .extracting(ExecutionEvent::id)
            .containsExactly(live.id());
        assertThat(events.lastSequence(run.id())).isEqualTo(1);
    }


    @Test
    @DisplayName("종료 표식이 없거나 순번이 빠지면 불완전이고, 종료 표식이 명시한 0 은 완전하다")
    void completenessFollowsExpectedCountAndSequence() throws Exception {
        String missingEnd = "fos-" + UUID.randomUUID();
        AgentExecution noEnd = running(missingEnd, now.minusSeconds(30));
        send(token, batch(List.of(call(token, missingEnd, missingEnd, "turn-1", "req-1", 1, now.minusSeconds(20), null))));

        String gap = "fos-" + UUID.randomUUID();
        AgentExecution gapped = running(gap, now.minusSeconds(30));
        send(token, batch(List.of(call(token, gap, gap, "turn-1", "req-1", 1, now.minusSeconds(20), null),
            call(token, gap, gap, "turn-1", "req-3", 3, now.minusSeconds(18), null),
            end(token, gap, gap, "turn-1", 3, now.minusSeconds(20)))));

        String zero = "fos-" + UUID.randomUUID();
        AgentExecution answeredNothing = running(zero, now.minusSeconds(30));
        send(token, batch(List.of(end(token, zero, zero, "turn-1", 0, now.minusSeconds(20)))));

        ModelSessionTrace unknown = roundTrips.sessions(noEnd.id()).get(0);
        assertThat(unknown.complete()).isFalse();
        assertThat(unknown.expected()).isNull();
        assertThat(roundTrips.sessions(gapped.id()).get(0).complete()).isFalse();
        ModelSessionTrace none = roundTrips.sessions(answeredNothing.id()).get(0);
        assertThat(none.complete()).isTrue();
        assertThat(none.expected()).isZero();
        assertThat(none.calls()).isEmpty();
        assertThat(roundTrips.sessions(running("fos-" + UUID.randomUUID(), now).id())).isEmpty();
        assertThat(roundTrips.sessions(gapped.id(), Instant.now().minusSeconds(3_600))).isEmpty();
    }


    @Test
    @DisplayName("등록된 Hermes 하위 에이전트의 왕복은 origin 실행에 자식 session 으로 붙고, 등록이 없거나 루트가 다르면 버린다")
    void nativeChildRoundTripsNeedTheirRegistration() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        AgentExecution parent = finished(root, now.minusSeconds(60), now.minusSeconds(40));
        AgentExecution next = running(root, now.minusSeconds(5));
        String child = "child-" + UUID.randomUUID();
        bindings.saveAndFlush(HermesSessionBinding.of(PROFILE, child, parent, root, root));

        HttpResponse<String> registered = send(token, batch(List.of(
            call(token, root, child, "child-turn", "req-1", 1, now.minusSeconds(1), null),
            end(token, root, child, "child-turn", 1, now.minusSeconds(1)))));
        HttpResponse<String> unregistered = send(token, batch(List.of(
            call(token, root, "child-unknown", "child-turn", "req-1", 1, now.minusSeconds(1), null))));
        String otherRoot = "fos-" + UUID.randomUUID();
        running(otherRoot, now.minusSeconds(30));
        HttpResponse<String> wrongRoot = send(token, batch(List.of(
            call(token, otherRoot, child, "child-turn-2", "req-1", 1, now.minusSeconds(1), null))));

        assertThat(json.readTree(registered.body()).path("accepted").asInt()).isEqualTo(2);
        assertThat(json.readTree(unregistered.body()).path("accepted").asInt()).isZero();
        assertThat(json.readTree(wrongRoot.body()).path("accepted").asInt()).isZero();
        List<ModelSessionTrace> sessions = roundTrips.sessions(parent.id());
        assertThat(sessions).singleElement().satisfies(session -> {
            assertThat(session.sessionId()).isEqualTo(child);
            assertThat(session.child()).isTrue();
            assertThat(session.complete()).isTrue();
        });
        assertThat(events.findModelTrace(next.id())).isEmpty();
    }


    @Test
    @DisplayName("실행이 끝난 뒤 늦게 온 왕복도 호출이 시작한 때 돌던 실행에 붙고 다음 turn 에 붙지 않는다")
    void lateRoundTripGoesToRunOfThatTime() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        AgentExecution earlier = finished(root, now.minusSeconds(60), now.minusSeconds(5));
        AgentExecution later = running(root, now.minusSeconds(2));

        send(token, batch(List.of(call(token, root, root, "turn-1", "req-1", 1, now.minusSeconds(30), null))));

        assertThat(events.findModelTrace(earlier.id())).hasSize(1);
        assertThat(events.findModelTrace(later.id())).isEmpty();
    }


    @Test
    @DisplayName("서명이 틀리거나 다른 profile 의 토큰이면 저장하지 않고, 토큰이 없으면 401 이다")
    void rejectsForgedOtherProfileAndMissingToken() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        AgentExecution run = running(root, now.minusSeconds(30));

        ObjectNode forged = call(token, root, root, "turn-1", "req-1", 1, now.minusSeconds(10), null);
        forged.put("sig", "0".repeat(64));
        ObjectNode tampered = call(token, root, root, "turn-1", "req-2", 2, now.minusSeconds(10), null);
        tampered.put("duration_ms", 1);
        HttpResponse<String> forgedResponse = send(token, batch(List.of(forged, tampered)));
        HttpResponse<String> otherResponse = send(otherToken,
            batch(List.of(call(otherToken, root, root, "turn-1", "req-3", 3, now.minusSeconds(10), null))));
        HttpResponse<String> noToken = send(null, batch(List.of(call(token, root, root, "turn-1", "req-4", 4,
            now.minusSeconds(10), null))));

        assertThat(forgedResponse.statusCode()).isEqualTo(202);
        assertThat(json.readTree(forgedResponse.body()).path("accepted").asInt()).isZero();
        assertThat(json.readTree(otherResponse.body()).path("accepted").asInt()).isZero();
        assertThat(noToken.statusCode()).isEqualTo(401);
        assertThat(events.findModelTrace(run.id())).isEmpty();
    }


    @Test
    @DisplayName("캐시 읽기 칸은 받은 0 과 모름(null)을 구분해 남긴다")
    void keepsZeroAndUnknownCacheReadsApart() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        AgentExecution run = running(root, now.minusSeconds(30));

        send(token, batch(List.of(call(token, root, root, "turn-1", "req-1", 1, now.minusSeconds(10), 0L),
            call(token, root, root, "turn-1", "req-2", 2, now.minusSeconds(9), null))));

        assertThat(roundTrips.sessions(run.id()).get(0).calls())
            .extracting(ModelRoundTrip::cacheReadTokens)
            .containsExactly(0L, null);
    }


    private AgentExecution running(String root, Instant startedAt) {
        return executions.save(AgentExecution.builder()
            .userId(owner.id())
            .agentId(agent.id())
            .profileName(PROFILE)
            .hermesSessionId(root)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(startedAt)
            .build());
    }


    private AgentExecution finished(String root, Instant startedAt, Instant finishedAt) {
        return executions.save(AgentExecution.builder()
            .userId(owner.id())
            .agentId(agent.id())
            .profileName(PROFILE)
            .hermesSessionId(root)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .timing(startedAt, finishedAt)
            .build());
    }


    private ObjectNode call(String bearer, String root, String session, String turn, String request, int sequence,
        Instant startedAt, Long cacheRead) {
        ObjectNode node = base("model_call", root, session, turn);
        node.put("request_id", sha256(request));
        node.put("sequence", sequence);
        node.put("started_at", startedAt.toEpochMilli());
        node.put("ended_at", startedAt.toEpochMilli() + 1_500);
        node.put("duration_ms", 1_500);
        node.put("input_tokens", 1_200);
        node.put("output_tokens", 80);
        if (cacheRead == null) {
            node.putNull("cache_read_tokens");
        } else {
            node.put("cache_read_tokens", cacheRead);
        }
        node.put("reasoning_tokens", 30);
        node.putNull("cache_write_tokens");
        node.put("describe_calls", sequence == 1 ? 2 : 0);
        node.putNull("expected");
        return signed(bearer, node);
    }


    private ObjectNode end(String bearer, String root, String session, String turn, int expected, Instant observedAt) {
        ObjectNode node = base("model_turn_end", root, session, turn);
        node.putNull("request_id");
        node.putNull("sequence");
        node.put("started_at", observedAt.toEpochMilli());
        for (String empty : List.of("ended_at", "duration_ms", "input_tokens", "output_tokens", "cache_read_tokens",
            "reasoning_tokens", "cache_write_tokens", "describe_calls")) {
            node.putNull(empty);
        }
        node.put("expected", expected);
        return signed(bearer, node);
    }


    private ObjectNode base(String kind, String root, String session, String turn) {
        ObjectNode node = json.createObjectNode();
        node.put("kind", kind);
        node.put("root_session_id", root);
        node.put("session_id", session);
        node.put("turn_id", sha256(turn));
        return node;
    }


    private ObjectNode signed(String bearer, ObjectNode node) {
        List<String> lines = new ArrayList<>(List.of("v1-model-trace"));
        for (String name : SIGNED) {
            lines.add(node.get(name).isNull() ? "" : node.get(name).asString());
        }
        node.put("sig", hmac(sha256(bearer), String.join("\n", lines)));
        return node;
    }


    private String batch(List<ObjectNode> records) {
        ObjectNode body = json.createObjectNode();
        body.put("v", 1);
        ArrayNode items = body.putArray("records");
        records.forEach(items::add);
        return body.toString();
    }


    private HttpResponse<String> send(String bearer, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + PATH))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        return InternalResponseContract.check(client.send(request.build(), HttpResponse.BodyHandlers.ofString()));
    }


    private static String sha256(String raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }


    private static String hmac(String key, String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
