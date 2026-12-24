package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.connector.approval.application.dto.FinancialPrepareStage;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.domain.ConnectorCallError;
import com.bifos.assistant.hermes.infra.HttpHermesConnectorClient;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 준비 2초 제한 두 곳, Control Plane 의 읽기 제한과 대시보드 plugin 의 제한을 제품 값 그대로 따로 본다. */
class FinancialPrepareTimeLimitTest extends FinancialConnectorTestBase {
    @Override
    String pluginScript() {
        return "conditional_plugin_http.py";
    }


    @Test
    @DisplayName("준비 응답이 2.5초 걸리면 제품 클라이언트는 2초 제한에서 끝내고, 읽기 제한을 늘린 검사용 클라이언트는 결과를 받는다")
    void onlyProductClientStopsSlowResponse() throws Exception {
        byte[] answer = "{\"ok\":true,\"result\":{\"v\":1,\"executionArgs\":{},\"summary\":{}}}".getBytes(StandardCharsets.UTF_8);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            server.setExecutor(executor);
            server.createContext("/", exchange -> {
                try (exchange) {
                    exchange.getRequestBody().readAllBytes();
                    Thread.sleep(Duration.ofMillis(2500));
                    exchange.sendResponseHeaders(200, answer.length);
                    exchange.getResponseBody().write(answer);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            });
            server.start();
            var slow = new HttpHermesConnectorClient(new HermesProperties(properties.profileKeyDir(),
                "http://127.0.0.1:" + server.getAddress().getPort(), properties.dashboardToken(), properties.sharedListenerBaseUrl(),
                null, null, Duration.ofSeconds(2), Duration.ofSeconds(5)), attachmentDirectory);

            assertThat(slow.prepare(profile, "tossinvest", "tool", "{}").error()).isEqualTo(ConnectorCallError.UNAVAILABLE);
            UntimedPrepareTestBase.liftReadTimeout(slow);
            assertThat(slow.prepare(profile, "tossinvest", "tool", "{}").ok()).isTrue();
        } finally {
            server.stop(0);
        }
    }


    @Test
    @DisplayName("준비가 2.5초 걸리면 대시보드 plugin 이 2초 제한에서 끊어 승인과 알림을 남기지 않는다")
    void pluginStopsSlowPrepare() {
        UntimedPrepareTestBase.liftReadTimeout(client);
        String sha = client.readCatalog().getFirst().executionGuardManifestSha256();
        control("configure", Map.of("profile", profile, "mode", "slow-prepare", "guard", Map.of("v", 1,
            "protocol", "approval-claim-v2", "bindingId", bindingId.toString(), "connectionId", connectionId.toString(),
            "connectionUpdatedAt", connectionRevision.toString(), "manifestSha256", sha)));

        // plugin 의 제한이 없으면 대역 SDK 의 요청 제한이 뒤늦게 걸려 PREPARE_TOOL 로 끝난다. 단계로 어느 제한인지 가린다.
        assertThatThrownBy(() -> producer.request(profile, session, session, UUID.randomUUID().toString(),
            "mcp__tossinvest__create_conditional_order", "create_conditional_order", FinancialConditionalProducerRoundTripTest.create("abc")))
                .isInstanceOfSatisfying(FinancialPrepareRejected.class,
                    rejected -> assertThat(rejected.stage()).isEqualTo(FinancialPrepareStage.PREPARE_HTTP));

        assertThat(jdbc.queryForObject("select count(*) from connector_action where user_id = ?", Long.class, user.id())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from notification where user_id = ?", Long.class, user.id())).isZero();
        assertThat(counters().path("prepare").intValue()).isEqualTo(1);
        assertThat(counters().path("financial").intValue()).isZero();
    }
}
