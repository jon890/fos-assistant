package com.bifos.assistant.hermes;

import com.bifos.assistant.hermes.infra.HermesProfileKeyStore;
import com.bifos.assistant.hermes.infra.client.HttpHermesRunsClient;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.runtime.application.dto.SessionRuntime;
import com.bifos.assistant.runtime.domain.SubagentSessionUsage;
import com.bifos.assistant.testsupport.TestHermesProperties;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 실제로 돈 provider 와 모델을 v0.21.5 응답 모양에서 읽는지 본다.
 *
 * <p>가짜는 운영 Hermes 에서 확인한 모양이다(2026-09-29). 세션 조회는 {@code session} 안에 {@code model} 을 두고
 * provider 칸을 주지 않는다. 실행 조회는 {@code runtime} 에 실제로 돈 provider 와 모델을 싣는다.
 */
class HermesRuntimeReadTest {

    private final HermesProfileKeyStore keyStore = mock(HermesProfileKeyStore.class);
    private final Map<String, String> bodies = new HashMap<>();
    private HttpServer server;
    private HttpHermesRunsClient client;
    private String baseUrl;


    @BeforeEach
    void start() throws IOException {
        when(keyStore.resolve("dad")).thenReturn("dad-key");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = bodies.getOrDefault(exchange.getRequestURI().getPath(), "{}");
            byte[] payload = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            exchange.getResponseBody().write(payload);
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/p/dad";
        client = new HttpHermesRunsClient(
            keyStore,
            TestHermesProperties.of(
                "keys",
                "https://hermes-dashboard.example.com",
                "test-dashboard-token",
                "https://hermes-listener.example.com",
                Duration.ofMillis(10),
                Duration.ofSeconds(1),
                Duration.ofSeconds(2),
                Duration.ofSeconds(2)),
            Duration.ofSeconds(1));
    }


    @AfterEach
    void stop() {
        server.stop(0);
    }


    @Test
    @DisplayName("세션 조회는 session 안의 model 을 읽는다")
    void sessionQueryReadsModelInsideSession() {
        bodies.put(
            "/p/dad/api/sessions/sess-1",
            "{\"object\":\"session\",\"session\":{\"id\":\"sess-1\",\"model\":\"example-fast\"}}");

        SessionRuntime runtime = client.readSessionRuntime(baseUrl, "dad", "sess-1");

        assertThat(runtime).isNotNull();
        assertThat(runtime.model()).isEqualTo("example-fast");
        assertThat(runtime.provider()).isNull();
    }


    @Test
    @DisplayName("도는 실행은 요청 모델을 무시하고 실행 번호로 조회한 실제 제공자와 모델만 확인한다")
    void readsOnlyLiveRuntime() {
        bodies.put("/p/dad/v1/runs/open", """
            {"status":"running","model":"requested","provider":"requested","runtime":{"model":"actual","provider":"served"}}
            """);
        assertThat(client.readRunRuntime(baseUrl, "dad", "open")).isEqualTo(new SessionRuntime("actual", "served"));
        bodies.put("/p/dad/v1/runs/open", """
            {"status":"running","model":"requested","provider":"requested","runtime":{"model":"actual"}}
            """);
        assertThat(client.readRunRuntime(baseUrl, "dad", "open").confirmed()).isFalse();
    }


    @Test
    @DisplayName("실행 조회는 runtime 의 provider 와 모델을 결과에 싣는다")
    void runQueryCarriesRuntimeProviderAndModelInResult() {
        // 기본값으로 보낸 실행이라 model 칸은 profile 이름을 되돌려 준다.
        bodies.put(
            "/p/dad/v1/runs/run-1",
            "{\"run_id\":\"run-1\",\"status\":\"completed\",\"session_id\":\"sess-1\",\"model\":\"dad\","
                + "\"runtime\":{\"provider\":\"openai-codex\",\"model\":\"example-fast\",\"route_source\":\"global\"}}");

        HermesRunResult result = client.awaitCompletion(
            new HermesRunCommand("dad", baseUrl, "안녕", null, null, null, null, null), "run-1");

        assertThat(result.runtime()).isNotNull();
        assertThat(result.runtime().provider()).isEqualTo("openai-codex");
        assertThat(result.runtime().model()).isEqualTo("example-fast");
        assertThat(result.model()).as("model 칸은 요청을 되돌려 준 값 그대로다").isEqualTo("dad");
    }


    @Test
    @DisplayName("자식 session의 중첩 응답에서 id와 source와 최종 카운터를 읽는다")
    void readsFinalSubagentUsageFromNestedSession() {
        bodies.put(
            "/p/dad/api/sessions/child-1",
            "{\"session\":{\"id\":\"child-1\",\"source\":\"subagent\","
                + "\"parent_session_id\":\"parent-1\",\"model\":\"example-fast\","
                + "\"started_at\":10.25,\"ended_at\":12.75,\"input_tokens\":100,"
                + "\"output_tokens\":40,\"cache_read_tokens\":20,\"cache_write_tokens\":5}}");

        SubagentSessionUsage usage = client.readSubagentUsage(baseUrl, "dad", "child-1");

        assertThat(usage).isNotNull();
        assertThat(usage.id()).isEqualTo("child-1");
        assertThat(usage.source()).isEqualTo("subagent");
        assertThat(usage.parentSessionId()).isEqualTo("parent-1");
        assertThat(usage.inclusiveInputTokens()).isEqualTo(125L);
        assertThat(usage.outputTokens()).isEqualTo(40L);
        assertThat(usage.durationMs()).isEqualTo(2_500L);
    }


    @Test
    @DisplayName("자식 session 응답에 provider 가 없으면 billing_provider 를 읽는다")
    void readsSubagentBillingProviderWhenProviderIsAbsent() {
        bodies.put(
            "/p/dad/api/sessions/child-1",
            "{\"session\":{\"id\":\"child-1\",\"source\":\"subagent\","
                + "\"model\":\"example-fast\",\"billing_provider\":\"example-provider\"}}");

        SubagentSessionUsage usage = client.readSubagentUsage(baseUrl, "dad", "child-1");

        assertThat(usage).isNotNull();
        assertThat(usage.provider()).isEqualTo("example-provider");
    }


    @Test
    @DisplayName("자식 session 응답에 provider 가 있으면 billing_provider 보다 먼저 읽는다")
    void prefersSubagentProviderOverBillingProvider() {
        bodies.put(
            "/p/dad/api/sessions/child-1",
            "{\"session\":{\"id\":\"child-1\",\"source\":\"subagent\","
                + "\"provider\":\"served-provider\",\"billing_provider\":\"example-provider\"}}");

        SubagentSessionUsage usage = client.readSubagentUsage(baseUrl, "dad", "child-1");

        assertThat(usage).isNotNull();
        assertThat(usage.provider()).isEqualTo("served-provider");
    }


    @Test
    @DisplayName("자식 session 응답에 provider 와 billing_provider 가 모두 없으면 provider 를 비운다")
    void leavesSubagentProviderNullWhenAbsent() {
        bodies.put(
            "/p/dad/api/sessions/child-1",
            "{\"session\":{\"id\":\"child-1\",\"source\":\"subagent\",\"model\":\"example-fast\"}}");

        SubagentSessionUsage usage = client.readSubagentUsage(baseUrl, "dad", "child-1");

        assertThat(usage).isNotNull();
        assertThat(usage.provider()).isNull();
    }


    @Test
    @DisplayName("자식 사용량의 음수, 소수, long 범위 밖 토큰은 모르는 값으로 둔다")
    void rejectsInvalidSubagentTokenNumbers() {
        bodies.put(
            "/p/dad/api/sessions/child-1",
            "{\"session\":{\"id\":\"child-1\",\"source\":\"subagent\","
                + "\"parent_session_id\":\"parent-1\",\"input_tokens\":-1,"
                + "\"output_tokens\":1.5,\"cache_read_tokens\":9223372036854775808,"
                + "\"cache_write_tokens\":0}}");

        SubagentSessionUsage usage = client.readSubagentUsage(baseUrl, "dad", "child-1");

        assertThat(usage).isNotNull();
        assertThat(usage.inputTokens()).isNull();
        assertThat(usage.outputTokens()).isNull();
        assertThat(usage.cacheReadTokens()).isNull();
        assertThat(usage.cacheWriteTokens()).isZero();
    }


    @Test
    @DisplayName("요청한 child id와 다른 session 응답은 사용량으로 쓰지 않는다")
    void rejectsWrongSessionId() {
        bodies.put("/p/dad/api/sessions/child-1", "{\"session\":{\"id\":\"other\"}}");

        assertThat(client.readSubagentUsage(baseUrl, "dad", "child-1")).isNull();
    }
}
