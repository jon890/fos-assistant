package com.bifos.assistant.hermes.infra;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.hermes.domain.ConnectorCallError;
import com.bifos.assistant.testsupport.TestHermesProperties;
import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.web.client.RestClient;

/** 금융 준비의 읽기 제한이다. 멈춘 서버를 실제로 끊는지는 짧은 제한으로 보고, 운영 값은 따로 본다. */
class HttpHermesConnectorPrepareTimeoutTest {
    @Test
    @Timeout(20)
    @DisplayName("대시보드가 답하지 않으면 읽기 제한에서 끊어 실패하고 다시 보내지 않는다")
    void silentDashboardIsCutAtReadTimeout() throws Exception {
        var release = new CountDownLatch(1);
        var releasedByCap = new AtomicBoolean();
        var calls = new AtomicInteger();
        var executor = Executors.newCachedThreadPool();
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(executor);
        server.createContext("/", exchange -> {
            calls.incrementAndGet();
            try {
                // 읽기 제한이 사라져도 테스트가 멈추지 않게 상한을 둔다. 상한으로 풀리면 아래 단언이 실패한다.
                if (!release.await(5, TimeUnit.SECONDS)) {
                    releasedByCap.set(true);
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();
        try {
            String url = "http://" + InetAddress.getLoopbackAddress().getHostAddress() + ":" + server.getAddress().getPort();
            var properties = TestHermesProperties.of("unused", url, "test-dashboard-token", url, Duration.ofMillis(700), Duration.ofMinutes(5), Duration.ofSeconds(2), Duration.ofSeconds(2));
            var client = HttpHermesConnectorGuard.prepareClient(RestClient.create(), properties, Duration.ofMillis(300));
            var result = HttpHermesConnectorGuard.prepare(client, url, "test-dashboard-token", "demo",
                HttpHermesConnectorGuard.body("test-profile", "tool", "{}"));
            assertThat(releasedByCap).as("서버가 상한까지 기다린 뒤 끊은 것이 아니라 읽기 제한이 먼저 끊었다").isFalse();
            assertThat(result.error()).isEqualTo(ConnectorCallError.UNAVAILABLE);
            assertThat(calls.get()).isEqualTo(1);
        } finally {
            release.countDown();
            server.stop(0);
            executor.shutdown();
            assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
    }


    @Test
    @DisplayName("운영의 준비 읽기 제한은 대시보드 한도(15초)보다 길고 금융 준비 기한(22초)보다 짧은 17초다")
    void productionReadTimeoutFitsTheDeadline() {
        assertThat(HttpHermesConnectorGuard.PREPARE_READ_TIMEOUT).isEqualTo(Duration.ofSeconds(17));
    }
}
