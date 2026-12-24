package com.bifos.assistant.hermes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.bifos.assistant.hermes.application.dto.ConnectorApprovedExecution;
import com.bifos.assistant.hermes.application.dto.ConnectorCallSucceeded;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.infra.HttpHermesConnectorClient;
import com.bifos.assistant.hermes.infra.SandboxAttachmentDirectory;
import com.bifos.assistant.shared.util.Sha256;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** Control Plane 이 부른 플러그인 도구 가운데 성공한 것만 연결의 사용으로 알리는지 본다. */
class HttpHermesConnectorUseTest {
    private static final String BASE = "https://dashboard.example.test";
    private static final String DEMO = "demo-notes";
    private static final String PROFILE = "user-demo";
    private static final String TOOL = "mcp__demo__write_note";
    private static final String OK = "{\"ok\":true,\"result\":{\"v\":1,\"executionArgs\":{},\"summary\":{}}}";
    private static final String FAILED = "{\"ok\":false,\"error\":\"forbidden\"}";

    private final List<Object> published = new ArrayList<>();
    private MockRestServiceServer server;
    private RestClient rest;

    @TempDir
    Path attachmentRoot;


    @BeforeEach
    void setUp() {
        var builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        rest = builder.build();
    }


    @Test
    @DisplayName("승인한 실행과 준비, 상품 고르기가 성공하면 호출한 profile 과 플러그인을 알린다")
    void announcesEverySuccessfulCall() {
        server.expect(ExpectedCount.times(4), anything()).andRespond(withSuccess(OK, MediaType.APPLICATION_JSON));

        assertThat(callAll(client(published::add))).allMatch(CallResult::ok);

        assertThat(published).hasSize(4).containsOnly(new ConnectorCallSucceeded(PROFILE, DEMO));
        server.verify();
    }


    @Test
    @DisplayName("실패한 호출과 연결 확인은 알리지 않는다")
    void failedCallsAndVerificationAreSilent() {
        server.expect(ExpectedCount.times(4), anything()).andRespond(withSuccess(FAILED, MediaType.APPLICATION_JSON));
        server.expect(anything()).andRespond(withSuccess(OK, MediaType.APPLICATION_JSON));
        HttpHermesConnectorClient client = client(published::add);

        assertThat(callAll(client)).noneMatch(CallResult::ok);
        assertThat(client.call(DEMO, "list_scopes", Map.of()).ok()).isTrue();

        assertThat(published).isEmpty();
        server.verify();
    }


    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
        연결 거절 | {"status":"HUMAN_ACTION_REQUIRED","message":"연결이 필요하다","handoff":{"code":"TOKEN_REJECTED","need":"connection"}}
        로그인에서 멈춤 | {"status":"HUMAN_ACTION_REQUIRED","message":"로그인이 필요하다","handoff":{"code":"LOGIN_REQUIRED","need":"login","tab":"T1"}}
        넘기기 칸만 있음 | {"handoff":{"code":"CAPTCHA","need":"captcha","tab":"T1"}}
        """)
    @DisplayName("오류는 아니지만 사람에게 넘기고 멈춘 실행은 알리지 않고 결과는 그대로 돌려준다")
    void handedOffCallsAreSilent(String scenario, String result) {
        server.expect(anything()).andRespond(withSuccess("{\"ok\":true,\"result\":" + result + "}", MediaType.APPLICATION_JSON));

        CallResult answer = client(published::add).execute(PROFILE, DEMO, TOOL, "{}");

        assertThat(answer.ok()).isTrue();
        assertThat(answer.result().has("handoff")).isTrue();
        assertThat(published).as(scenario).isEmpty();
        server.verify();
    }


    @Test
    @DisplayName("사용을 알리지 못해도 이미 실행된 호출의 결과는 그대로 돌려준다")
    void publishingFailureKeepsResult() {
        server.expect(anything()).andRespond(withSuccess(OK, MediaType.APPLICATION_JSON));

        CallResult result = client(event -> {
            throw new IllegalStateException("listener");
        }).execute(PROFILE, DEMO, TOOL, "{}");

        assertThat(result.ok()).isTrue();
    }


    private static List<CallResult> callAll(HttpHermesConnectorClient client) {
        String sha = Sha256.hex("{}");
        String ticket = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(("{\"argsSha256\":\"" + sha + "\"}").getBytes(StandardCharsets.UTF_8)) + "." + "s".repeat(43);
        return List.of(
            client.execute(PROFILE, DEMO, TOOL, "{}"),
            client.prepare(PROFILE, DEMO, TOOL, "{}"),
            client.prepareOffer(PROFILE, DEMO, TOOL, "{}"),
            client.executeApproved(PROFILE, DEMO, TOOL, new ConnectorApprovedExecution(ticket, "{}", sha)));
    }


    private HttpHermesConnectorClient client(ApplicationEventPublisher events) {
        var client = new HttpHermesConnectorClient(
            new HermesProperties("unused", BASE, "test-dashboard-token", BASE, null, null, null, null),
            new SandboxAttachmentDirectory(attachmentRoot.toString()), null, events);
        for (String field : List.of("client", "executeClient", "prepareClient", "offerClient")) {
            ReflectionTestUtils.setField(client, field, rest);
        }
        return client;
    }
}
