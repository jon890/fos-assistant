package com.bifos.assistant.hermes;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import com.bifos.assistant.hermes.application.dto.ProfileModelDefaults;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.infra.ProfileModelDefaultsClient;
import com.bifos.assistant.testsupport.LogCapture;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** profile 기본값 조회가 실패했을 때 로그와 캐시를 본다. */
class ProfileModelDefaultsClientTest {
    private static final String TOKEN = "SYNTHETIC_DASHBOARD_TOKEN";
    private static final String BODY = "SYNTHETIC_DASHBOARD_BODY";

    private volatile int status = 503;
    private volatile String responseBody = BODY;
    private final AtomicInteger calls = new AtomicInteger();
    private HttpServer server;
    private ProfileModelDefaultsClient client;


    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            calls.incrementAndGet();
            byte[] body = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        client = new ProfileModelDefaultsClient(new HermesProperties(
            "keys", "http://127.0.0.1:" + server.getAddress().getPort(), TOKEN, null, null, null, null, null, null));
    }


    @AfterEach
    void stop() {
        server.stop(0);
    }


    @Test
    @DisplayName("기본 제공자가 이름만 있는 제공자면 제공자와 모델은 없음으로 읽고 설정한 강도는 남긴다")
    void readsNamedOnlyProviderAsNoDefault() {
        status = 200;
        responseBody = "{\"provider\":\"fos-unselected\",\"model\":\"fos-unselected\",\"reasoningEffort\":\"medium\"}";

        assertThat(client.readCurrent("dad")).isEqualTo(new ProfileModelDefaults(null, null, "medium"));
    }


    @Test
    @DisplayName("조회가 실패하면 profile 과 예외 종류, HTTP 상태를 WARN 으로 한 번 남기고 보관 시간 동안 다시 부르지 않는다")
    void warnsOnceWithStatusAndCachesFailure() {
        try (LogCapture logs = LogCapture.of(ProfileModelDefaultsClient.class)) {
            assertThat(client.read("dad")).isNull();
            assertThat(client.read("dad")).isNull();

            assertThat(calls).hasValue(1);
            assertThat(logs.messages(Level.WARN)).singleElement().asString()
                .contains("profile=dad", "status=503", "kind=")
                .doesNotContain(TOKEN, BODY);
        }
    }
}
