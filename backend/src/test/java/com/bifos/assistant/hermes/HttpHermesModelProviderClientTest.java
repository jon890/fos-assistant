package com.bifos.assistant.hermes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.infra.HttpHermesModelProviderClient;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** 대시보드 plugin 의 {@code GET /api/model-providers} 답을 선언 목록으로 읽는다. */
class HttpHermesModelProviderClientTest {
    private static final String BASE = "https://dashboard.example.test";
    private static final String URL = BASE + "/api/model-providers";
    private static final String CLAUDE = "{\"id\":\"claude-subscription\",\"categoryName\":\"Claude\","
        + "\"providerLabel\":\"Claude 구독\",\"hermesProvider\":\"claude-subscription\","
        + "\"models\":[{\"id\":\"haiku\",\"label\":\"Haiku\",\"efforts\":[\"low\",\"medium\"]}],"
        + "\"tokenReaders\":[\"anthropic\"],\"installable\":true,\"pluginSettings\":{}}";
    private HttpHermesModelProviderClient client;
    private MockRestServiceServer server;


    @BeforeEach
    void setUp() {
        var builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new HttpHermesModelProviderClient(
            new HermesProperties("unused", BASE + "/", "test-dashboard-token", BASE, null, null, null, null));
        ReflectionTestUtils.setField(client, "client", builder.build());
    }


    @Test
    @DisplayName("서비스 토큰으로 불러 선언의 칸을 읽는다")
    void readsDeclarations() {
        server.expect(requestTo(URL))
            .andExpect(method(HttpMethod.GET))
            .andExpect(header("Authorization", "Bearer test-dashboard-token"))
            .andRespond(withSuccess("{\"providers\":[" + CLAUDE + "]}", MediaType.APPLICATION_JSON));

        List<ModelProviderDeclaration> providers = client.listProviders();

        assertThat(providers).containsExactly(new ModelProviderDeclaration(
            "claude-subscription",
            "Claude",
            "Claude 구독",
            "claude-subscription",
            List.of(new ModelProviderDeclaration.Model("haiku", "Haiku", List.of("low", "medium"))),
            List.of("anthropic"),
            true));
        server.verify();
    }


    @Test
    @DisplayName("필수 칸이 빠진 선언은 버리고 나머지를 낸다")
    void dropsIncompleteDeclarations() {
        String broken = CLAUDE.replace("\"hermesProvider\":\"claude-subscription\",", "").replace("claude-subscription", "broken");
        server.expect(requestTo(URL))
            .andRespond(withSuccess("{\"providers\":[" + broken + "," + CLAUDE + "]}", MediaType.APPLICATION_JSON));

        assertThat(client.listProviders()).extracting(ModelProviderDeclaration::id).containsExactly("claude-subscription");
    }


    @Test
    @DisplayName("대시보드가 실패하거나 모양이 틀리면 HERMES_UNAVAILABLE 이다")
    void failureIsUnavailable() {
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        assertThatThrownBy(() -> client.listProviders())
            .isInstanceOf(ApiException.class)
            .extracting(error -> ((ApiException)error).code())
            .isEqualTo(ErrorCode.HERMES_UNAVAILABLE);

        server.reset();
        server.expect(requestTo(URL)).andRespond(withSuccess("{\"providers\":{}}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.listProviders()).isInstanceOf(ApiException.class);
    }
}
