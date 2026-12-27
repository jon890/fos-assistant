package com.bifos.assistant.hermes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.BindValues;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.infra.HermesProfileKeyStore;
import com.bifos.assistant.hermes.infra.HttpHermesConnectorClient;
import com.bifos.assistant.hermes.infra.HttpHermesDashboardClient;
import com.bifos.assistant.hermes.infra.client.HttpHermesRunsClient;
import com.bifos.assistant.hermes.infra.SandboxAttachmentDirectory;
import com.bifos.assistant.runtime.application.dto.RunImage;
import com.bifos.assistant.testsupport.TestHermesProperties;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Hermes 와 대시보드에 보내는 본문의 칸과 값을 통째로 고정한다. 본문을 Map 으로 만들던 때의 모양과 같아야 하고, 없는 칸이 null 로 나가지 않아야 한다. */
class HermesRequestBodyShapeTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final AtomicReference<String> received = new AtomicReference<>();
    private final HermesProfileKeyStore keyStore = mock(HermesProfileKeyStore.class);
    private HttpServer server;
    private String baseUrl;
    private String response = "{}";
    private HttpHermesConnectorClient connectors;
    private HttpHermesDashboardClient dashboard;
    private HttpHermesRunsClient runs;

    @TempDir
    Path attachmentRoot;


    @BeforeEach
    void start() throws IOException {
        when(keyStore.resolve("kid")).thenReturn("kid-key");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] sent = exchange.getRequestBody().readAllBytes();
            if (sent.length > 0) {
                received.set(new String(sent, StandardCharsets.UTF_8));
            }
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        Duration second = Duration.ofSeconds(1);
        HermesProperties properties = TestHermesProperties.of(
            "keys", baseUrl, "dashboard-token", baseUrl, Duration.ofMillis(10), second, second, second);
        connectors = new HttpHermesConnectorClient(properties, new SandboxAttachmentDirectory(attachmentRoot.toString()));
        dashboard = new HttpHermesDashboardClient(properties);
        runs = new HttpHermesRunsClient(keyStore, properties, second);
    }


    @AfterEach
    void stop() {
        server.stop(0);
    }


    @Test
    @DisplayName("바인딩 설치의 본문은 값의 자리마다 정한 칸만 싣고 없는 guard 와 cycle 은 싣지 않는다")
    void bindBodies() {
        response = "{\"profile\":\"kid\",\"plugin\":\"demo\",\"enabled\":true,\"restart_required\":false}";
        String frame = "{\"profile\":\"kid\",\"plugin\":\"demo\",\"enabled\":true,\"sandbox_owner\":\"u7\",\"bind\":%s}";

        connectors.bindConnector("kid", "demo", "c1", "u7");
        assertSent(frame.formatted("{\"vault\":\"c1\"}"));
        connectors.bindConnector("kid", "demo", "c1", "u7", null, false, new BindValues("https://cp.example.test/v", null));
        assertSent(frame.formatted("{\"vault\":\"c1\",\"values_url\":\"https://cp.example.test/v\"}"));
        connectors.bindConnector("kid", "demo", "c1", "u7", null, false, BindValues.relay("https://cp.example.test/r"));
        assertSent(frame.formatted("{\"vault\":\"c1\",\"relay_url\":\"https://cp.example.test/r\"}"));
        JsonNode guard = JSON.readTree("{\"v\":1,\"none\":null}");
        connectors.bindConnector("kid", "demo", "c1", "u7", guard, true, new BindValues(null, Map.of()));
        assertSent(frame.formatted("{\"vault\":\"c1\",\"values\":{},\"guard\":{\"v\":1,\"none\":null},\"cycle\":\"off\"}"));
    }


    @Test
    @DisplayName("해제와 도구 호출, 목록, 환경 값 쓰기의 본문은 정한 칸만 싣는다")
    void connectorBodies() {
        response = "{\"profile\":\"kid\",\"plugin\":\"demo\",\"enabled\":false,\"restart_required\":false}";
        connectors.unbindConnector("kid", "demo", "u7");
        assertSent("{\"profile\":\"kid\",\"plugin\":\"demo\",\"enabled\":false,\"sandbox_owner\":\"u7\"}");

        response = "{\"ok\":false,\"error\":\"unavailable\"}";
        connectors.call("demo", "check", Map.of("KEY", "값"));
        assertSent("{\"tool\":\"check\",\"values\":{\"KEY\":\"값\"}}");
        connectors.call("demo", "check", Map.of(), "https://cp.example.test/t");
        assertSent("{\"tool\":\"check\",\"values\":{},\"oauth_token_url\":\"https://cp.example.test/t\"}");
        connectors.listTools("demo", Map.of("KEY", "값"));
        assertSent("{\"values\":{\"KEY\":\"값\"}}");

        response = "{\"profile\":\"kid\",\"key\":\"NAME\",\"restart_required\":true}";
        connectors.putEnv("kid", "NAME", "값");
        assertSent("{\"profile\":\"kid\",\"key\":\"NAME\",\"value\":\"값\"}");
    }


    @Test
    @DisplayName("profile 만들기와 환경 값, 성격 쓰기의 본문은 정한 칸만 싣는다")
    void dashboardBodies() {
        dashboard.createProfile("kid", "mcp-example");
        assertSent("{\"name\":\"kid\",\"no_skills\":true,\"mcp_token\":\"mcp-example\"}");
        dashboard.putEnv("kid", "NAME", "값");
        assertSent("{\"profile\":\"kid\",\"key\":\"NAME\",\"value\":\"값\"}");
        dashboard.putSoul("kid", "성격");
        assertSent("{\"content\":\"성격\"}");
    }


    @Test
    @DisplayName("실행 제출의 본문은 빈 effort 와 session, 지시를 빼고 사진이 있으면 user 메시지로 싣는다")
    void runBodies() {
        response = "{\"run_id\":\"run-1\"}";
        runs.submit(new HermesRunCommand("kid", baseUrl, "안녕", " ", null, "p1", "m1", " "));
        assertSent("{\"input\":\"안녕\",\"provider\":\"p1\",\"model\":\"m1\"}");

        runs.submit(new HermesRunCommand("kid", baseUrl, "안녕", "지시", "s1", "p1", "m1", "high",
            List.of(new RunImage("1번째 사진", "data:image/png;base64,AAAA"))));
        assertSent("""
            {"input":[{"role":"user","content":[{"type":"text","text":"안녕"},{"type":"text","text":"1번째 사진"},
            {"type":"image_url","image_url":{"url":"data:image/png;base64,AAAA"}}]}],
            "provider":"p1","model":"m1","model_options":{"reasoning":{"effort":"high"}},"session_id":"s1","instructions":"지시"}
            """);
    }


    @Test
    @DisplayName("끼우기와 잃은 실행 해제의 본문은 정한 칸만 싣는다")
    void steerAndResolveBodies() {
        runs.steer(baseUrl, "kid", "run-1", "덧붙임");
        assertSent("{\"input\":\"덧붙임\"}");

        response = "{\"status\":\"unknown\",\"admission_id\":\"a1\",\"execution_generation\":3}";
        runs.lookupRun(baseUrl, "kid", "run-1");
        assertSent("{\"admission_id\":\"a1\",\"execution_generation\":3}");

        response = "{\"status\":\"Unknown\"}";
        runs.lookupRun(baseUrl, "kid", "run-1");
        assertSent("{\"admission_id\":\"\",\"execution_generation\":0}");
    }


    private void assertSent(String expected) {
        assertThat(JSON.readTree(received.getAndSet(null))).isEqualTo(JSON.readTree(expected));
    }
}
