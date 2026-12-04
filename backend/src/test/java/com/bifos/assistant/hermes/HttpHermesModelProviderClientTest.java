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
    @DisplayName("토큰 칸의 형식과 수명, 안내를 읽고, Java 정규식으로 읽히지 않으면 토큰 칸만 비운다")
    void readsCredential() {
        String withCredential = CLAUDE.replace("\"pluginSettings\":{}", "\"pluginSettings\":{},\"credential\":{"
            + "\"env\":\"X_TOKEN\",\"pattern\":\"^sk-[a-z]{4,}$\",\"lifetimeDays\":365,\"noticeBeforeDays\":30,"
            + "\"guide\":{\"howTo\":\"만드는 법\",\"notices\":[\"안내 하나\"]}}");
        String badPattern = withCredential.replace("^sk-[a-z]{4,}$", "(?P<x>a)").replace("claude-subscription", "bad");
        server.expect(requestTo(URL))
            .andRespond(withSuccess("{\"providers\":[" + withCredential + "," + badPattern + "]}", MediaType.APPLICATION_JSON));

        List<ModelProviderDeclaration> providers = client.listProviders();

        assertThat(providers.get(0).credential())
            .isEqualTo(new ModelProviderDeclaration.Credential("^sk-[a-z]{4,}$", 365, 30, "만드는 법", List.of("안내 하나")));
        assertThat(providers.get(0).credential().accepts("sk-abcd")).isTrue();
        assertThat(providers.get(0).credential().accepts("sk-ab")).isFalse();
        assertThat(providers.get(1).id()).isEqualTo("bad");
        assertThat(providers.get(1).credential()).isNull();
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


    @Test
    @DisplayName("가격 칸과 실패 패턴을 읽고, 모르는 종류나 읽히지 않는 패턴의 항목만 뺀 뒤 첫 번째로 맞는 항목으로 나눈다")
    void readsPricingAndFailures() {
        String withFailures = CLAUDE.replace("\"pluginSettings\":{}", "\"pluginSettings\":{},"
            + "\"pricing\":{\"provider\":\"anthropic\",\"stripSuffixes\":[\"[1m]\"]},\"failures\":["
            + "{\"kind\":\"QUOTA\",\"pattern\":\"resets at (?<resetAt>\\\\d{4}-\\\\d{2}-\\\\d{2}T[0-9:]{8}Z)\",\"notice\":\"한도 {resetAt}\"},"
            + "{\"kind\":\"TIMEOUT\",\"pattern\":\"x\",\"notice\":\"모름\"},"
            + "{\"kind\":\"AUTH\",\"pattern\":\"(\",\"notice\":\"깨짐\"},"
            + "{\"kind\":\"AUTH\",\"pattern\":\"HTTP 401\",\"notice\":\"인증\"}]");
        server.expect(requestTo(URL))
            .andRespond(withSuccess("{\"providers\":[" + withFailures + "]}", MediaType.APPLICATION_JSON));

        ModelProviderDeclaration declaration = client.listProviders().getFirst();

        assertThat(declaration.pricing()).isEqualTo(new ModelProviderDeclaration.Pricing("anthropic", List.of("[1m]")));
        assertThat(declaration.pricing().priceModel("sonnet[1m]")).isEqualTo("sonnet");
        assertThat(declaration.failures()).extracting(ModelProviderDeclaration.Failure::notice).containsExactly("한도 {resetAt}", "인증");
        assertThat(declaration.classify("limit. The plan limit resets at 2100-01-01T00:00:00Z."))
            .contains(new ModelProviderDeclaration.FailureMatch(
                ModelProviderDeclaration.FailureKind.QUOTA, "한도 {resetAt}", "2100-01-01T00:00:00Z"));
        assertThat(declaration.classify("Provider said: HTTP 401: no login"))
            .contains(new ModelProviderDeclaration.FailureMatch(ModelProviderDeclaration.FailureKind.AUTH, "인증", null));
        assertThat(declaration.classify("other")).isEmpty();
    }

}
