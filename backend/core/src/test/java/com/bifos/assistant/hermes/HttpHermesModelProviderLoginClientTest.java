package com.bifos.assistant.hermes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.bifos.assistant.hermes.application.dto.ModelProviderLoginPoll;
import com.bifos.assistant.hermes.application.dto.ModelProviderLoginStart;
import com.bifos.assistant.hermes.application.dto.ModelProviderVerification;
import com.bifos.assistant.hermes.infra.client.HttpHermesModelProviderLoginClient;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TestHermesProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** 대시보드 plugin 의 구독 로그인 경로를 부르고 답을 읽는다. */
class HttpHermesModelProviderLoginClientTest {
    private static final String BASE = "https://dashboard.example.test";
    private static final String LOGINS = BASE + "/api/model-provider-logins";
    private static final String ACCESS = "SyntheticAccessValue";
    private static final String DEVICE = "SyntheticDeviceValue";
    private HttpHermesModelProviderLoginClient client;
    private MockRestServiceServer server;


    @BeforeEach
    void setUp() {
        var builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new HttpHermesModelProviderLoginClient(
            TestHermesProperties.of("unused", BASE + "/", "test-dashboard-token", BASE));
        ReflectionTestUtils.setField(client, "client", builder.build());
    }


    @Test
    @DisplayName("코드 받기, 승인 묻기, 구독 확인은 서비스 토큰과 plugin 이 받는 칸만 보내고 답을 읽는다")
    void callsEachPath() {
        expect(LOGINS + "/start", "{\"provider\":\"sub\"}",
            "{\"outcome\":\"STARTED\",\"userCode\":\"ABCD\",\"verificationUrl\":\"https://company.example.test\","
                + "\"intervalSeconds\":5,\"expiresInSeconds\":900,\"login\":\"" + DEVICE + "\"}");
        expect(LOGINS + "/poll", "{\"provider\":\"sub\",\"login\":\"" + DEVICE + "\"}",
            "{\"outcome\":\"APPROVED\",\"accessToken\":\"" + ACCESS + "\",\"refreshToken\":\"r\",\"expiresInSeconds\":null}");
        expect(BASE + "/api/model-provider-credentials/verify",
            "{\"provider\":\"sub\",\"value\":\"" + ACCESS + "\",\"model\":\"m1\"}", "{\"outcome\":\"QUOTA\"}");

        ModelProviderLoginStart started = client.start("sub");
        ModelProviderLoginPoll approved = client.poll("sub", DEVICE);

        assertThat(started).isEqualTo(new ModelProviderLoginStart(
            ModelProviderLoginStart.Outcome.STARTED, "ABCD", "https://company.example.test", 5, 900, DEVICE));
        assertThat(approved).isEqualTo(new ModelProviderLoginPoll(ModelProviderLoginPoll.Outcome.APPROVED, ACCESS, "r", null));
        assertThat(client.verify("sub", ACCESS, "m1")).isEqualTo(ModelProviderVerification.QUOTA);
        assertThat(started.toString()).doesNotContain(DEVICE);
        assertThat(approved.toString()).doesNotContain(ACCESS);
        server.verify();
    }


    @ParameterizedTest
    @ValueSource(strings = {"{\"outcome\":\"APPROVED\"}", "{\"outcome\":\"LATER\"}", "{}", "[]"})
    @DisplayName("토큰이 빠진 승인이나 모르는 답은 HERMES_UNAVAILABLE 이라 승인으로 보지 않는다")
    void rejectsMalformedAnswer(String answer) {
        expect(LOGINS + "/poll", "{\"provider\":\"sub\",\"login\":\"" + DEVICE + "\"}", answer);

        assertThatThrownBy(() -> client.poll("sub", DEVICE))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.HERMES_UNAVAILABLE));
    }


    @Test
    @DisplayName("부르지 못하면 HERMES_UNAVAILABLE 이고 메시지에 보낸 값과 받은 글이 없다")
    void failureHidesSecrets() {
        server.expect(requestTo(BASE + "/api/model-provider-credentials/verify"))
            .andRespond(withStatus(HttpStatus.BAD_REQUEST).body("echo " + ACCESS));

        assertThatThrownBy(() -> client.verify("sub", ACCESS, "m1"))
            .isInstanceOfSatisfying(ApiException.class, ex -> {
                assertThat(ex.code()).isEqualTo(ErrorCode.HERMES_UNAVAILABLE);
                assertThat(ex.getMessage()).doesNotContain(ACCESS);
            });
    }


    private void expect(String url, String body, String answer) {
        server.expect(requestTo(url))
            .andExpect(method(HttpMethod.POST))
            .andExpect(header("Authorization", "Bearer test-dashboard-token"))
            .andExpect(content().json(body, JsonCompareMode.STRICT))
            .andRespond(withSuccess(answer, MediaType.APPLICATION_JSON));
    }
}
