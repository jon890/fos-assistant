package com.bifos.assistant.hermes.infra.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunEventType;
import com.bifos.assistant.hermes.application.dto.HermesRunLookup;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRequestRejected;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.infra.HermesProfileKeyStore;
import com.bifos.assistant.runtime.application.dto.SubagentSessionLookup;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TestHermesProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Hermes 실행 조회를 Control Plane 의 실행 결과로 읽는지 본다(docs/features/platform/hermes-upgrade/design.md 의 「조회 응답 읽기」).
 *
 * <p>대역 서버는 경로마다 정한 답을 차례로 내고, 다 쓰면 마지막 답을 되풀이한다. 받은 요청은 「메서드 경로 본문」 으로 남긴다.
 */
class HttpHermesRunsClientCompatTest {

    private static final String LOST = "{\"status\":\"unknown\",\"session_id\":\"s1\",\"admission_id\":\"adm-1\","
        + "\"execution_generation\":3,\"output\":\"\",\"usage\":{}}";

    private final Map<String, Deque<Answer>> answers = new ConcurrentHashMap<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private HttpServer server;
    private String baseUrl;
    private HermesRunTerminals terminals;
    private HttpHermesRunsClient client;
    /** 요청이 닿았을 때 답하기 전에 부른다. 답보다 먼저 일어나는 일을 흉내 낸다. */
    private volatile Consumer<String> onArrival = key -> {
    };


    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::answer);
        // 중지 요청을 답하는 도중에 조회를 받아야 하므로 요청마다 스레드를 쓴다.
        server.setExecutor(executor);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        HermesProfileKeyStore keys = mock(HermesProfileKeyStore.class);
        when(keys.resolve("dad")).thenReturn("dad-key");
        HermesProperties properties = TestHermesProperties.of(
            "keys",
            "https://hermes-dashboard.example.com",
            "test-dashboard-token",
            "https://hermes-listener.example.com",
            Duration.ofMillis(10),
            Duration.ofSeconds(1),
            Duration.ofSeconds(2),
            Duration.ofSeconds(2));
        terminals = new HermesRunTerminals();
        HermesRunReplay replay = new HermesRunReplay(keys, properties, JsonMapper.builder().build(), Duration.ofSeconds(2));
        client = new HttpHermesRunsClient(keys, properties, Duration.ofSeconds(1), terminals, replay);
    }


    @AfterEach
    void stop() {
        server.stop(0);
        executor.shutdownNow();
    }


    @Test
    @DisplayName("제출을 4xx 로 거절하면 거절로, 5xx 면 닿지 못한 것으로 올리고, 돌던 실행의 404 는 거절로 보지 않는다")
    void distinguishesRejectedRun() {
        var runnable = new HermesRunCommand("dad", baseUrl, "안녕", null, null, "provider", "model", null);
        for (int status : List.of(400, 401, 409)) {
            on("POST /v1/runs", status, "{}");
            assertThatThrownBy(() -> client.submit(runnable)).as("제출 " + status).isInstanceOfSatisfying(HermesRequestRejected.class,
                rejected -> assertThat(rejected.code()).isEqualTo(ErrorCode.HERMES_UNAVAILABLE));
        }
        on("POST /v1/runs", 503, "{}");
        assertThatThrownBy(() -> client.submit(runnable)).isInstanceOf(ApiException.class).isNotInstanceOf(HermesRequestRejected.class);
        on("GET /v1/runs/run-1", 404, "{}");
        assertThatThrownBy(() -> client.awaitCompletion(command(), "run-1")).isInstanceOf(ApiException.class).isNotInstanceOf(HermesRequestRejected.class);
    }


    @Test
    @DisplayName("없는 실행의 404 는 모르는 실행이다")
    void readsMissingRun() {
        on("GET /v1/runs/run-1", 404, "{}");
        assertThat(client.lookupRun(baseUrl, "dad", "run-1").state()).isEqualTo(HermesRunLookup.State.NOT_FOUND);
    }


    @Test
    @DisplayName("하위 session 조회의 404 만 없는 session 으로 보고 일시 오류와 잘못된 응답은 조회 실패로 돌려준다")
    void distinguishesMissingSubagentSession() {
        on("GET /api/sessions/missing", 404, "{}");
        on("GET /api/sessions/unavailable", 503, "{}");
        on("GET /api/sessions/bad", 200, "{\"session\":{\"id\":\"other\"}}");

        assertThat(client.lookupSubagentSession(baseUrl, "dad", "missing").state()).isEqualTo(SubagentSessionLookup.State.NOT_FOUND);
        assertThat(client.lookupSubagentSession(baseUrl, "dad", "unavailable").state()).isEqualTo(SubagentSessionLookup.State.UNAVAILABLE);
        assertThat(client.lookupSubagentSession(baseUrl, "dad", "bad").state()).isEqualTo(SubagentSessionLookup.State.UNAVAILABLE);
        assertThat(client.readSubagentUsage(baseUrl, "dad", "missing")).isNull();
        assertThat(client.readSubagentUsage(baseUrl, "dad", "unavailable")).isNull();
    }


    @Test
    @DisplayName("하위 session이 있으면 종료 시각과 사용량을 읽고 기존 사용량 조회 결과도 그대로다")
    void readsSubagentSessionUsage() {
        on("GET /api/sessions/child", 200,
            "{\"session\":{\"id\":\"child\",\"source\":\"subagent\",\"started_at\":1,\"ended_at\":2,\"input_tokens\":3}}");

        SubagentSessionLookup lookup = client.lookupSubagentSession(baseUrl, "dad", "child");
        assertThat(lookup.state()).isEqualTo(SubagentSessionLookup.State.FOUND);
        assertThat(lookup.usage().endedAt()).isEqualTo(2.0);
        assertThat(lookup.usage().inputTokens()).isEqualTo(3L);
        assertThat(client.readSubagentUsage(baseUrl, "dad", "child")).isEqualTo(lookup.usage());
    }


    @Test
    @DisplayName("v0.23.2 의 queued 는 도는 것으로 보고 다시 물어 끝난 결과를 받는다")
    void queuedKeepsPolling() {
        on("GET /v1/runs/run-1", 200,
            "{\"status\":\"queued\",\"admission_id\":\"adm-1\",\"execution_generation\":1}",
            "{\"status\":\"completed\",\"admission_id\":\"adm-1\",\"execution_generation\":1,\"output\":\"답\"}");
        on("GET /v1/runs/run-1/events", 404, "");

        HermesRunResult result = client.awaitCompletion(command(), "run-1");

        assertThat(result.succeeded()).isTrue();
        assertThat(result.output()).isEqualTo("답");
        assertThat(result.pendingSteerKnown()).isFalse();
    }


    @Test
    @DisplayName("잃은 실행은 조회 경로에서 두 칸으로 해제하고 Hermes 가 모르는 실행으로 돌려준다")
    void lostRunIsReleasedOnLookup() {
        on("GET /v1/runs/run-1", 200, LOST);
        on("POST /v1/runs/run-1/resolve-unknown", 200, "{\"run_id\":\"run-1\"}");

        HermesRunLookup lookup = client.lookupRun(baseUrl, "dad", "run-1");

        assertThat(lookup.state()).isEqualTo(HermesRunLookup.State.NOT_FOUND);
        assertThat(requests).containsExactly(
            "GET /v1/runs/run-1 ",
            "POST /v1/runs/run-1/resolve-unknown {\"admission_id\":\"adm-1\",\"execution_generation\":3}");
        assertThat(terminals.settled("dad", "run-1")).isTrue();
    }


    @Test
    @DisplayName("turn 을 기다리다 잃은 실행을 만나면 해제하고 REMOTE_RUN_LOST 로 실패한다")
    void lostRunFailsTheTurn() {
        on("GET /v1/runs/run-1", 200, LOST);
        on("POST /v1/runs/run-1/resolve-unknown", 200, "{}");

        assertThatThrownBy(() -> client.awaitCompletion(command(), "run-1"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.REMOTE_RUN_LOST));
        assertThat(requests).contains(
            "POST /v1/runs/run-1/resolve-unknown {\"admission_id\":\"adm-1\",\"execution_generation\":3}");
    }


    @Test
    @DisplayName("해제 요청이 닿지 않으면 실패로 올리고 해제한 것으로 기억하지 않는다")
    void connectionFailureIsNotTreatedAsReleased() {
        HermesSessionRuns unreachable = new HermesSessionRuns(
            TestHermesProperties.of("keys", "https://d.example.com", "t", "https://l.example.com",
                Duration.ofMillis(10), Duration.ofMillis(200), Duration.ofMillis(200), Duration.ofSeconds(1)),
            terminals,
            null);
        JsonNode lost = JsonMapper.builder().build().readTree(LOST);

        assertThatThrownBy(() -> unreachable.resolve("http://127.0.0.1:1", "dad-key", "dad", "run-1", lost))
            .isInstanceOf(ApiException.class);
        assertThat(terminals.settled("dad", "run-1")).isFalse();
    }


    @Test
    @DisplayName("해제가 409 면 다시 물어 풀렸으면 해제로 보고, 아직 잃은 상태면 실패로 올린다")
    void conflictRereadsBeforeTrusting() {
        on("GET /v1/runs/run-1", 200, LOST,
            "{\"status\":\"cancelled\",\"admission_id\":\"adm-1\",\"execution_generation\":3}");
        on("POST /v1/runs/run-1/resolve-unknown", 409, "{\"error\":{\"code\":\"stale_generation\"}}");
        assertThat(client.lookupRun(baseUrl, "dad", "run-1").state()).isEqualTo(HermesRunLookup.State.NOT_FOUND);

        on("GET /v1/runs/run-2", 200, LOST.replace("adm-1", "adm-2"));
        on("POST /v1/runs/run-2/resolve-unknown", 409, "{\"error\":{\"code\":\"stale_generation\"}}");
        assertThatThrownBy(() -> client.lookupRun(baseUrl, "dad", "run-2")).isInstanceOf(ApiException.class);
        assertThat(terminals.settled("dad", "run-2")).isFalse();
    }


    @Test
    @DisplayName("해제가 500 이면 실패로 올리고 다음 조회에서 다시 해제를 보낸다")
    void serverErrorRetriesOnNextLookup() {
        on("GET /v1/runs/run-1", 200, LOST);
        on("POST /v1/runs/run-1/resolve-unknown", 500, "{}", "{}");

        assertThatThrownBy(() -> client.lookupRun(baseUrl, "dad", "run-1")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> client.lookupRun(baseUrl, "dad", "run-1")).isInstanceOf(ApiException.class);
        assertThat(requests).filteredOn(request -> request.startsWith("POST")).hasSize(2);
    }


    @Test
    @DisplayName("v0.23.2 의 cancelled 는 끝 사건과 중지 기록으로 사용자 중지와 정상 종료로 끊긴 실행을 나눈다")
    void cancelledIsSplitByTerminalAndStopRecord() {
        String cancelled = "{\"status\":\"cancelled\",\"admission_id\":\"adm-1\",\"execution_generation\":1}";
        on("GET /v1/runs/run-1/events", 404, "");

        on("GET /v1/runs/run-1", 200, cancelled);
        terminals.record("dad", "run-1", terminal(HermesRunEventType.RUN_CANCELLED, null, false));
        assertThat(client.lookupRun(baseUrl, "dad", "run-1").result().status()).isEqualTo("cancelled");

        terminals.record("dad", "run-1", terminal(HermesRunEventType.RUN_INTERRUPTED, null, false));
        HermesRunResult interrupted = client.lookupRun(baseUrl, "dad", "run-1").result();
        assertThat(interrupted.status()).isEqualTo("interrupted");
        assertThat(interrupted.pendingSteerKnown()).isFalse();

        assertThat(client.lookupRun(baseUrl, "dad", "run-1").result().status()).isEqualTo("interrupted");

        on("POST /v1/runs/run-1/stop", 200, "{\"status\":\"stopping\"}");
        client.stop(baseUrl, "dad", "run-1");
        assertThat(client.lookupRun(baseUrl, "dad", "run-1").result().status()).isEqualTo("cancelled");
    }


    @Test
    @DisplayName("중지 기록은 중지 요청을 보내기 전에 남겨, 응답 전에 읽은 cancelled 도 사용자 중지로 본다")
    void stopIsRecordedBeforeTheRequest() {
        // Hermes 는 중지 응답을 보내기 전에 실행을 cancelled 로 바꾼다. 그 사이 완료 대기가 조회한 것과 같은 때를 본다.
        on("GET /v1/runs/run-1", 200, "{\"status\":\"cancelled\",\"admission_id\":\"adm-1\",\"execution_generation\":1}");
        on("GET /v1/runs/run-1/events", 404, "");
        on("POST /v1/runs/run-1/stop", 200, "{\"status\":\"stopping\"}");
        List<String> seenAtStop = new CopyOnWriteArrayList<>();
        onArrival = key -> {
            if (key.equals("POST /v1/runs/run-1/stop")) {
                seenAtStop.add(client.lookupRun(baseUrl, "dad", "run-1").result().status());
            }
        };

        client.stop(baseUrl, "dad", "run-1");

        assertThat(seenAtStop).containsExactly("cancelled");
    }


    @Test
    @DisplayName("응답을 받지 못한 중지도 기록으로 남아, 뒤에 읽은 cancelled 를 사용자 중지로 본다")
    void failedStopIsStillRecorded() {
        on("GET /v1/runs/run-1", 200, "{\"status\":\"cancelled\",\"admission_id\":\"adm-1\",\"execution_generation\":1}");
        on("GET /v1/runs/run-1/events", 404, "");
        on("POST /v1/runs/run-1/stop", 503, "{}");

        assertThatThrownBy(() -> client.stop(baseUrl, "dad", "run-1")).isInstanceOf(ApiException.class);

        assertThat(client.lookupRun(baseUrl, "dad", "run-1").result().status()).isEqualTo("cancelled");
    }


    @Test
    @DisplayName("조회에 없는 error 와 pending_steer 는 남은 끝 사건이나 보관분 다시 읽기로 채우고, 둘 다 없으면 모른다고 표시한다")
    void fillsMissingFieldsFromTerminal() {
        String failed = "{\"status\":\"failed\",\"admission_id\":\"adm-1\",\"execution_generation\":1}";
        on("GET /v1/runs/run-1", 200, failed);
        terminals.record("dad", "run-1", terminal(HermesRunEventType.RUN_FAILED, "⚠️ Provider authentication failed: all", true));
        HermesRunResult kept = client.lookupRun(baseUrl, "dad", "run-1").result();
        assertThat(kept.providerBlocked()).isTrue();
        assertThat(kept.pendingSteer()).isEqualTo("넘어간 글");
        assertThat(kept.pendingSteerKnown()).isTrue();

        on("GET /v1/runs/run-1/events", 200,
            "data: {\"event\": \"run.failed\", \"error\": \"provider down\", \"pending_steer\": null}\n\n");
        HermesRunResult replayed = client.lookupRun(baseUrl, "dad", "run-1").result();
        assertThat(replayed.error()).isEqualTo("provider down");
        assertThat(replayed.pendingSteerKnown()).isTrue();

        on("GET /v1/runs/run-1/events", 404, "");
        HermesRunResult unknown = client.lookupRun(baseUrl, "dad", "run-1").result();
        assertThat(unknown.error()).isNull();
        assertThat(unknown.pendingSteerKnown()).isFalse();
    }


    @Test
    @DisplayName("잃은 실행에 보낸 중지가 409 unknown_execution 이면 해제하고 정상으로 돌아온다")
    void stopOfLostRunReleasesIt() {
        on("POST /v1/runs/run-1/stop", 409, "{\"error\":{\"code\":\"unknown_execution\",\"message\":\"unknown_execution\"}}");
        on("GET /v1/runs/run-1", 200, LOST);
        on("POST /v1/runs/run-1/resolve-unknown", 200, "{}");

        client.stop(baseUrl, "dad", "run-1");

        assertThat(requests).anyMatch(request -> request.startsWith("POST /v1/runs/run-1/resolve-unknown"));
        assertThat(terminals.stopped("dad", "run-1")).isTrue();
    }


    @Test
    @DisplayName("미리 풀기는 잃은 실행만 해제하고 끝난 실행은 기억해 다시 묻지 않으며 모르는 실행은 그냥 둔다")
    void releaseIfLostTouchesOnlyLostRuns() {
        on("GET /v1/runs/run-1", 200, LOST);
        on("POST /v1/runs/run-1/resolve-unknown", 200, "{}");
        on("GET /v1/runs/run-2", 200, "{\"status\":\"completed\",\"admission_id\":\"adm-2\",\"execution_generation\":1}");
        on("GET /v1/runs/run-3", 404, "{}");

        client.releaseIfLost(baseUrl, "dad", "run-1");
        client.releaseIfLost(baseUrl, "dad", "run-2");
        client.releaseIfLost(baseUrl, "dad", "run-2");
        client.releaseIfLost(baseUrl, "dad", "run-3");
        client.releaseIfLost(baseUrl, "dad", "run-3");

        assertThat(requests).containsExactly(
            "GET /v1/runs/run-1 ",
            "POST /v1/runs/run-1/resolve-unknown {\"admission_id\":\"adm-1\",\"execution_generation\":3}",
            "GET /v1/runs/run-2 ",
            "GET /v1/runs/run-3 ");
    }


    @Test
    @DisplayName("실행 조회에 빈 문자열이 오면 끝 사건의 실제 모델과 제공자를 함께 확인한다")
    void blankRuntimeUsesTerminalPair() {
        on("GET /v1/runs/run-1", 200, """
            {"status":"completed","model":"requested","provider":"requested-provider","runtime":{"model":"","provider":" "}}
            """);
        terminals.record("dad", "run-1", new HermesRunTerminal(HermesRunEventType.RUN_COMPLETED, null, null, false, "served", "actual"));
        var runtime = client.lookupRun(baseUrl, "dad", "run-1").result().runtime();
        assertThat(runtime.confirmed()).isTrue();
        assertThat(runtime.model()).isEqualTo("served");
        assertThat(runtime.provider()).isEqualTo("actual");
    }


    @Test
    @DisplayName("조회와 끝 사건이 서로 다른 칸만 주면 실제로 쓴 짝으로 확정하지 않는다")
    void partialSourcesDoNotConfirmPair() {
        on("GET /v1/runs/run-1", 200, """
            {"status":"completed","runtime":{"model":"first"}}
            """);
        terminals.record("dad", "run-1", new HermesRunTerminal(HermesRunEventType.RUN_COMPLETED, null, null, false, null, "second"));
        var runtime = client.lookupRun(baseUrl, "dad", "run-1").result().runtime();
        assertThat(runtime.confirmed()).isFalse();
    }


    @Test
    @DisplayName("실행 조회와 끝 사건에 실제 사용 근거가 없으면 요청한 짝을 확인값으로 쓰지 않는다")
    void requestedPairIsNotProof() {
        on("GET /v1/runs/run-1", 200, """
            {"status":"completed","model":"requested","provider":"requested-provider","runtime":{"model":"","provider":"","requested":{"model":"requested","provider":"requested-provider"}}}
            """);
        terminals.record("dad", "run-1", terminal(HermesRunEventType.RUN_COMPLETED, null, false));
        var runtime = client.lookupRun(baseUrl, "dad", "run-1").result().runtime();
        assertThat(runtime == null || !runtime.confirmed()).isTrue();
    }


    @Test
    @DisplayName("보관한 종료 사건이 제공자만 알려 주면 정산용으로 남기되 조회 모델과 합쳐 확정하지 않는다")
    void replayKeepsProviderWithoutConfirmation() {
        on("GET /v1/runs/run-1", 200, """
            {"status":"completed","runtime":{"model":"M","provider":" "}}
            """);
        on("GET /v1/runs/run-1/events", 200, """
            data: {"event":"run.completed","data":{"runtime":{"provider":"B"}}}

            """);
        var runtime = client.lookupRun(baseUrl, "dad", "run-1").result().runtime();
        assertThat(runtime.model()).isEqualTo("M");
        assertThat(runtime.provider()).isEqualTo("B");
        assertThat(runtime.confirmed()).isFalse();
    }


    private static HermesRunTerminal terminal(HermesRunEventType event, String error, boolean withPending) {
        return new HermesRunTerminal(event, error, withPending ? "넘어간 글" : null, withPending, null, null);
    }


    private HermesRunCommand command() {
        return new HermesRunCommand("dad", baseUrl, "안녕", null, null, null, null, null);
    }


    private void on(String request, int status, String... bodies) {
        Deque<Answer> queue = new ArrayDeque<>();
        for (String body : bodies) {
            queue.add(new Answer(status, body));
        }
        answers.put(request, queue);
    }


    private void answer(HttpExchange exchange) throws IOException {
        String key = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        requests.add(key + " " + body);
        onArrival.accept(key);
        Deque<Answer> queue = answers.get(key);
        Answer answer = queue == null ? new Answer(404, "{}") : queue.size() > 1 ? queue.poll() : queue.peek();
        byte[] payload = answer.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set(
            "Content-Type", key.endsWith("/events") ? "text/event-stream" : "application/json");
        exchange.sendResponseHeaders(answer.status(), payload.length == 0 ? -1 : payload.length);
        if (payload.length > 0) {
            exchange.getResponseBody().write(payload);
        }
        exchange.close();
    }


    private record Answer(int status, String body) {
    }
}
