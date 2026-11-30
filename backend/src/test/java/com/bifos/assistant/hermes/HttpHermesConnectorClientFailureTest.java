package com.bifos.assistant.hermes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.bifos.assistant.hermes.application.port.DashboardCallFailed;
import com.bifos.assistant.hermes.application.port.DashboardCallFailed.Reason;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.infra.HttpHermesConnectorClient;
import com.bifos.assistant.hermes.infra.SandboxAttachmentDirectory;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.nio.file.Path;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** 대시보드 호출이 실패하면 원문 없이 까닭만 담은 {@link DashboardCallFailed} 로 끝나는지 본다. */
class HttpHermesConnectorClientFailureTest {
    private static final String BASE = "https://dashboard.example.test";
    private static final String DEMO = "demo-notes";
    private static final String PROFILE = "user-demo";
    private static final String SECRET = "MY_SECRET_ENV";
    private static final String DETAIL = "{\"detail\":\"" + SECRET + "\"}";
    private HttpHermesConnectorClient client;
    private MockRestServiceServer server;

    @TempDir
    Path attachmentRoot;


    @BeforeEach
    void setUp() {
        var builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new HttpHermesConnectorClient(
            new HermesProperties("unused", BASE, "test-dashboard-token", BASE, null, null, null, null),
            new SandboxAttachmentDirectory(attachmentRoot.toString()));
        ReflectionTestUtils.setField(client, "client", builder.build());
    }


    @DisplayName("설치의 5xx 는 HTTP 상태를 담고 원격 본문과 cause 는 담지 않는다")
    @Test
    void installServerErrorCarriesStatus() {
        server.expect(requestTo(BASE + "/api/connectors"))
            .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).body(DETAIL).contentType(MediaType.APPLICATION_JSON));

        DashboardCallFailed failed = failure(() -> client.bindConnector(PROFILE, DEMO, "c7", "u1", null));

        assertThat(failed.reason()).isEqualTo(Reason.HTTP_STATUS);
        assertThat(failed.status()).isEqualTo(503);
        assertThat(failed.getMessage()).isEqualTo("DashboardCallFailed reason=http_status status=503");
        server.verify();
    }


    @DisplayName("읽기 시간 초과는 timeout 이고 연결 실패는 바닥 예외 종류를 담은 transport 다")
    @Test
    void timeoutAndTransportAreDistinguished() {
        String url = BASE + "/api/connectors?profile=" + PROFILE;
        server.expect(requestTo(url)).andRespond(withException(new SocketTimeoutException(SECRET)));
        server.expect(requestTo(url)).andRespond(withException(new ConnectException(SECRET)));

        DashboardCallFailed timeout = failure(() -> client.readConnector(PROFILE, DEMO));
        DashboardCallFailed transport = failure(() -> client.readConnector(PROFILE, DEMO));

        assertThat(timeout.getMessage()).isEqualTo("DashboardCallFailed reason=timeout");
        assertThat(transport.getMessage()).isEqualTo("DashboardCallFailed reason=transport kind=ConnectException");
        server.verify();
    }


    @DisplayName("응답 모양이 틀리면 malformed 이고 틀린 칸 이름만 담는다")
    @Test
    void malformedNamesFieldOnly() {
        server.expect(requestTo(BASE + "/api/connectors"))
            .andRespond(withSuccess(
                "{\"profile\":\"user-demo\",\"plugin\":\"demo-notes\",\"enabled\":\"" + SECRET + "\"}",
                MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess("{\"" + SECRET + "\":1}", MediaType.APPLICATION_JSON));

        assertThat(failure(() -> client.bindConnector(PROFILE, DEMO, "c7", "u1", null)).getMessage())
            .isEqualTo("DashboardCallFailed reason=malformed field=enabled");
        assertThat(failure(client::readCatalog).getMessage())
            .isEqualTo("DashboardCallFailed reason=malformed field=catalog");
        server.verify();
    }


    @DisplayName("도구 목록과 금고 호출의 실패도 까닭을 담는다")
    @Test
    void toolListAndVaultCarryReason() {
        server.expect(requestTo(BASE + "/api/connectors/demo-notes/tools"))
            .andRespond(withStatus(HttpStatus.BAD_GATEWAY).body(DETAIL).contentType(MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connector-vault"))
            .andRespond(withSuccess("{\"ok\":false}", MediaType.APPLICATION_JSON));

        assertThat(failure(() -> client.listTools(DEMO, Map.of("token", SECRET))).status()).isEqualTo(502);
        assertThat(failure(() -> client.putVault("v1", DEMO, Map.of("token", SECRET))).getMessage())
            .isEqualTo("DashboardCallFailed reason=malformed field=ok");
        server.verify();
    }


    @DisplayName("로그 설명은 대시보드 실패면 까닭을, 다른 예외면 클래스 이름만 쓴다")
    @Test
    void describeKeepsOtherMessagesOut() {
        assertThat(DashboardCallFailed.describe(DashboardCallFailed.httpStatus(500)))
            .isEqualTo("DashboardCallFailed reason=http_status status=500");
        assertThat(DashboardCallFailed.describe(new IllegalArgumentException(SECRET)))
            .isEqualTo("IllegalArgumentException");
    }


    private static DashboardCallFailed failure(ThrowingCallable call) {
        DashboardCallFailed[] caught = new DashboardCallFailed[1];
        assertThatThrownBy(call).isInstanceOfSatisfying(DashboardCallFailed.class, ex -> {
            assertThat(ex.getCause()).isNull();
            assertThat(ex.toString()).doesNotContain(SECRET);
            caught[0] = ex;
        });
        return caught[0];
    }
}
