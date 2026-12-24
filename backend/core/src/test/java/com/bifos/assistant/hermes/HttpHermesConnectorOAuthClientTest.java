package com.bifos.assistant.hermes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Authorization;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Credentials;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Exchange;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Grant;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Mode;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Outcome;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.Token;
import com.bifos.assistant.hermes.application.port.ConnectorOAuthFlowConflict;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.infra.HttpHermesConnectorOAuthClient;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseActions;
import org.springframework.web.client.RestClient;

@ExtendWith(OutputCaptureExtension.class)
class HttpHermesConnectorOAuthClientTest {
    private static final String BASE = "https://dashboard.example.test";
    private static final String DEMO = "demo-notes";
    private static final String VAULT = "c1";
    private static final String NONCE = "nonce-from-begin";
    private static final String REDIRECT = "https://assistant.example/connections/oauth/callback";
    private static final String PENDING_URL = "https://assistant.example/internal/connector-token/p1.nonce-from-begin.signature";
    private static final String CURRENT_URL = "https://assistant.example/internal/connector-token/k1.signature";
    private static final Credentials APP = new Credentials("Iv1.example", "client-secret-example");
    private static final String REFRESH = "refresh-token-example";
    private static final String APP_BODY = """
        {"vault":"c1","connector":"demo-notes","client_id":"Iv1.example","client_secret":"client-secret-example",
        "refresh_token":"refresh-token-example"}
        """;
    private static final Path FIXTURES = Path.of("../hermes/plugins/dashboard-profile-api/tests/fixtures/connector-oauth");
    private HttpHermesConnectorOAuthClient client;
    private MockRestServiceServer server;


    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new HttpHermesConnectorOAuthClient(
            new HermesProperties("unused", BASE + "/", "test-dashboard-token", BASE, null, null, null, null));
        ReflectionTestUtils.setField(client, "client", builder.build());
    }


    @Test
    @DisplayName("파일 없는 교환과 갱신, 취소는 refresh token 을 본문과 응답으로만 주고받고 Hermes 공유 예시와 같은 모양이다")
    void consumesSharedStatelessFixtures() throws IOException {
        expect("exchange", fixture("exchange-stateless-request.json"))
            .andRespond(withSuccess(fixture("exchange-stateless-response.json"), MediaType.APPLICATION_JSON));
        expect("refresh", fixture("refresh-stateless-request.json"))
            .andRespond(withSuccess(fixture("refresh-stateless-response.json"), MediaType.APPLICATION_JSON));
        // 바꾸지 않은 갱신과 refresh token 이 빠진 교환의 답이다. 둘 다 응답에 refresh token 칸이 없다.
        expect("refresh", fixture("refresh-stateless-request.json"))
            .andRespond(withSuccess(fixture("refresh-response.json"), MediaType.APPLICATION_JSON));
        expect("refresh", fixture("refresh-stateless-request.json"))
            .andRespond(withSuccess("{\"outcome\":\"grant_revoked\"}", MediaType.APPLICATION_JSON));
        expect("exchange", fixture("exchange-stateless-request.json"))
            .andRespond(withSuccess(fixture("exchange-response.json"), MediaType.APPLICATION_JSON));
        expect("revoke", """
            {"vault":"c1","connector":"demo-notes","client_id":"Iv1.example","client_secret":"client-secret-example",
            "refresh_token":"refresh-token-example"}
            """).andRespond(withSuccess("{\"outcome\":\"ok\"}", MediaType.APPLICATION_JSON));
        Token token = new Token(Outcome.OK, "access-token-example", Instant.ofEpochSecond(1795000000));
        Exchange exchange = new Exchange(VAULT, DEMO, NONCE, APP, "code-from-redirect", "pkce-verifier-example", REDIRECT, PENDING_URL);

        Grant exchanged = client.exchangeStateless(exchange);
        assertThat(exchanged).isEqualTo(new Grant(token, "refresh-token-example", List.of("scope-a"), false));
        assertThat(exchanged.toString()).doesNotContain("refresh-token-example");
        assertThat(client.refresh(VAULT, DEMO, APP, "refresh-token-example"))
            .isEqualTo(new Grant(token, "rotated-refresh-token-example", List.of()));
        // 바꾸지 않은 갱신의 답에 refresh token 이 없으면 보낸 값이다.
        assertThat(client.refresh(VAULT, DEMO, APP, "refresh-token-example").refreshToken()).isEqualTo("refresh-token-example");
        assertThat(client.refresh(VAULT, DEMO, APP, "refresh-token-example").outcome()).isEqualTo(Outcome.GRANT_REVOKED);
        // 교환 답에 refresh token 이 없으면 받을 수 없는 답이다.
        assertThat(client.exchangeStateless(exchange).outcome()).isEqualTo(Outcome.UNAVAILABLE);
        assertThat(client.revoke(VAULT, DEMO, APP, null, "refresh-token-example")).isEqualTo(Outcome.OK);
        server.verify();
    }


    @Test
    @DisplayName("교환 답에 GitHub App 설치 여부 칸이 없거나(옛 Hermes) 참거짓이 아니면 설치 여부를 모름(null)으로 읽는다")
    void exchangeWithoutInstalledFieldLeavesItUnknown() throws IOException {
        String withoutField = fixture("exchange-stateless-response.json").replace(",\n  \"installed\": false", "");
        assertThat(withoutField).doesNotContain("installed");
        expect("exchange", fixture("exchange-stateless-request.json"))
            .andRespond(withSuccess(withoutField, MediaType.APPLICATION_JSON));
        expect("exchange", fixture("exchange-stateless-request.json"))
            .andRespond(withSuccess(withoutField.replace("\n}", ",\n  \"installed\": \"no\"\n}"), MediaType.APPLICATION_JSON));
        Exchange exchange = new Exchange(VAULT, DEMO, NONCE, APP, "code-from-redirect", "pkce-verifier-example", REDIRECT, PENDING_URL);

        Grant old = client.exchangeStateless(exchange);
        assertThat(old.outcome()).isEqualTo(Outcome.OK);
        assertThat(old.installed()).isNull();
        Grant odd = client.exchangeStateless(exchange);
        assertThat(odd.outcome()).isEqualTo(Outcome.OK);
        assertThat(odd.installed()).isNull();
        server.verify();
    }


    @Test
    @DisplayName("로그인 주소는 문서의 본문으로 만든다")
    void buildsTheAuthorizeUrlUsingTheDocumentedBody() {
        expect("authorize-url", """
            {"connector":"demo-notes","mode":"install","client_id":"Iv1.example","app_slug":"example-app",
            "redirect_uri":"%s","state":"state-example"}
            """.formatted(REDIRECT)).andRespond(withSuccess("{\"url\":\"https://accounts.example.test/install\"}", MediaType.APPLICATION_JSON));

        assertThat(client.authorizeUrl(new Authorization(DEMO, Mode.INSTALL, APP.clientId(),
            "example-app", REDIRECT, "state-example", null))).isEqualTo("https://accounts.example.test/install");
        server.verify();
    }


    @Test
    @DisplayName("대기 정리와 허락 취소는 토큰 유무에 맞게 보낸다")
    void discardsAndRevokesWithSeparateBodies() {
        expect("discard", """
            {"vault":"c1","connector":"demo-notes","nonce":"nonce-from-begin",
            "client_id":"Iv1.example","client_secret":"client-secret-example","access_token":"access-token-example"}
            """).andRespond(withSuccess("{\"ok\":true}", MediaType.APPLICATION_JSON));
        expect("revoke", """
            {"vault":"c1","connector":"demo-notes","client_id":"Iv1.example","client_secret":"client-secret-example",
            "access_token":"access-token-example","refresh_token":"refresh-token-example"}
            """).andRespond(withSuccess("{\"outcome\":\"grant_revoked\"}", MediaType.APPLICATION_JSON));

        client.discard(VAULT, DEMO, NONCE, APP, "access-token-example");
        assertThat(client.revoke(VAULT, DEMO, APP, "access-token-example", "refresh-token-example")).isEqualTo(Outcome.GRANT_REVOKED);
        server.verify();
    }


    @Test
    @DisplayName("5xx 응답이나 토큰 칸이 어긋난 응답은 일시 장애로 처리한다")
    void distinguishesTransportFailureFromProviderOutcome() {
        expect("refresh", APP_BODY).andRespond(withStatus(HttpStatus.BAD_GATEWAY)
            .contentType(MediaType.APPLICATION_JSON).body("{\"outcome\":\"grant_revoked\",\"detail\":\"client-secret-example\"}"));
        expect("refresh", APP_BODY).andRespond(withStatus(HttpStatus.FOUND)
            .contentType(MediaType.APPLICATION_JSON).body("{\"outcome\":\"grant_revoked\"}"));
        expect("refresh", APP_BODY).andRespond(withSuccess("{\"outcome\":\"unknown\"}", MediaType.APPLICATION_JSON));
        expect("refresh", APP_BODY)
            .andRespond(withSuccess("{\"outcome\":\"ok\",\"access_token\":\"test\",\"expires_at\":\"bad\"}", MediaType.APPLICATION_JSON));
        expect("refresh", APP_BODY).andRespond(withSuccess("{\"outcome\":\"app_rejected\"}", MediaType.APPLICATION_JSON));
        expect("refresh", APP_BODY)
            .andRespond(withSuccess("{\"outcome\":\"ok\",\"access_token\":\"example\",\"expires_at\":null}", MediaType.APPLICATION_JSON));

        for (int index = 0; index < 4; index++) {
            assertThat(client.refresh(VAULT, DEMO, APP, REFRESH).token()).isEqualTo(new Token(Outcome.UNAVAILABLE, null, null));
        }
        assertThat(client.refresh(VAULT, DEMO, APP, REFRESH).token()).isEqualTo(new Token(Outcome.APP_REJECTED, null, null));
        assertThat(client.refresh(VAULT, DEMO, APP, REFRESH).token()).isEqualTo(new Token(Outcome.OK, "example", null));
        server.verify();
    }


    @Test
    @DisplayName("HTTP 오류와 연결 실패의 종류를 로그에서 구분하고 원문은 남기지 않는다")
    void logsOnlyOAuthFailureKind(CapturedOutput output) {
        expect("refresh", APP_BODY).andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("upstream-body-example"));
        expect("refresh", APP_BODY).andRespond(request -> {
            throw new IOException("connection-message-example");
        });

        assertThat(client.refresh(VAULT, DEMO, APP, REFRESH).outcome()).isEqualTo(Outcome.UNAVAILABLE);
        assertThat(client.refresh(VAULT, DEMO, APP, REFRESH).outcome()).isEqualTo(Outcome.UNAVAILABLE);
        assertThat(output.getAll())
            .contains("action=refresh status=401 exception=Unauthorized", "action=refresh exception=ResourceAccessException")
            .doesNotContain("upstream-body-example", "connection-message-example", APP.clientSecret());
        server.verify();
    }


    @Test
    @DisplayName("대기 흐름 충돌은 구분하고 원격 오류의 비밀값은 예외에 남기지 않는다")
    void reportsConflictWithoutRemoteBody() {
        String body = """
            {"vault":"c1","connector":"demo-notes","nonce":"nonce-from-begin",
            "client_id":"Iv1.example","client_secret":"client-secret-example"}
            """;
        expect("discard", body).andRespond(withStatus(HttpStatus.CONFLICT).body("secret-from-upstream"));
        expect("discard", body).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).body("secret-from-upstream"));

        assertThatThrownBy(() -> client.discard(VAULT, DEMO, NONCE, APP, null))
            .isInstanceOf(ConnectorOAuthFlowConflict.class).hasNoCause();
        assertThatThrownBy(() -> client.discard(VAULT, DEMO, NONCE, APP, null))
            .isInstanceOf(IllegalStateException.class).hasNoCause().hasMessageNotContaining("secret-from-upstream");
        server.verify();
    }


    private ResponseActions expect(String action, String body) {
        return server.expect(requestTo(BASE + "/api/connector-oauth/" + action))
            .andExpect(method(HttpMethod.POST))
            .andExpect(header("Authorization", "Bearer test-dashboard-token"))
            .andExpect(content().json(body, JsonCompareMode.STRICT));
    }


    private static String fixture(String file) throws IOException {
        return Files.readString(FIXTURES.resolve(file));
    }
}
