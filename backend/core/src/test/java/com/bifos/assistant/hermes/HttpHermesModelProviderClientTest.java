package com.bifos.assistant.hermes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.hermes.infra.client.HttpHermesModelProviderClient;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TestHermesProperties;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
            TestHermesProperties.of("unused", BASE + "/", "test-dashboard-token", BASE));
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
    @DisplayName("버튼으로 연결하는 선언은 수명이 없어도 토큰 칸과 로그인 종류, 표식을 읽고, 수명이 숫자가 아니면 토큰 칸만 비운다")
    void readsLoginDeclaration() {
        String login = CLAUDE.replace("\"pluginSettings\":{}", "\"appearance\":{\"color\":\"slate\",\"letters\":\"G\"},"
            + "\"credential\":{\"pattern\":\"^[a-z]+$\",\"login\":\"xai-device\",\"guide\":{\"howTo\":\"연결 방법\",\"notices\":[]}}");
        String broken = login.replace("\"login\":", "\"lifetimeDays\":\"365\",\"login\":");
        server.expect(requestTo(URL))
            .andRespond(withSuccess("{\"providers\":[" + login + "," + broken + "," + CLAUDE + "]}", MediaType.APPLICATION_JSON));

        List<ModelProviderDeclaration> providers = client.listProviders();

        assertThat(providers.get(0).credential())
            .isEqualTo(new ModelProviderDeclaration.Credential("^[a-z]+$", null, null, "연결 방법", List.of(), "xai-device"));
        assertThat(providers.get(0).credential().byLogin()).isTrue();
        assertThat(providers.get(0).appearance()).isEqualTo(new ModelProviderDeclaration.Appearance("slate", "G"));
        assertThat(providers.get(1).credential()).isNull();
        assertThat(providers.get(2).appearance()).isNull();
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


    @Test
    @DisplayName("모델 목록이 비었거나 강도가 빈 모델이 있어도 선언을 버리지 않고, 읽었는지와 버전, 이름 규칙을 읽는다")
    void readsModelCatalog() {
        String catalog = "\"modelsRead\":true,\"runtimeVersion\":\"2.1.355\",\"modelIdPattern\":\"^claude-[a-z0-9]+(-[a-z0-9]+)*$\","
            + "\"modelNamePrefix\":\"claude-\",\"pluginSettings\":{}";
        String noEffort = CLAUDE.replace("[\"low\",\"medium\"]", "[]").replace("\"pluginSettings\":{}", catalog);
        String unread = CLAUDE.replaceAll("\"models\":\\[\\{.*?\\}\\]", "\"models\":[]")
            .replace("\"pluginSettings\":{}", catalog.replace("true", "false").replace("^claude-", "("));
        server.expect(requestTo(URL)).andRespond(
            withSuccess("{\"providers\":[" + noEffort + "," + unread + "," + CLAUDE + "]}", MediaType.APPLICATION_JSON));

        List<ModelProviderDeclaration> providers = client.listProviders();

        assertThat(providers).hasSize(3);
        ModelProviderDeclaration read = providers.get(0);
        assertThat(read.models().getFirst().efforts()).isEmpty();
        assertThat(read.modelsRead()).isTrue();
        assertThat(read.catalog().runtimeVersion()).isEqualTo("2.1.355");
        assertThat(read.acceptsModelId("claude-sonnet-9-9")).isTrue();
        assertThat(read.acceptsModelId("gpt-5")).isFalse();
        // 목록을 읽지 못했고 이름 규칙도 깨졌으면 추가만 막는다
        assertThat(providers.get(1).models()).isEmpty();
        assertThat(providers.get(1).modelsRead()).isFalse();
        assertThat(providers.get(1).acceptsModelId("claude-sonnet-9-9")).isFalse();
        // 이 칸을 모르는 옛 plugin 의 선언이다
        assertThat(providers.get(2).catalog()).isNull();
        assertThat(providers.get(2).modelsRead()).isTrue();
        assertThat(providers.get(2).acceptsModelId("claude-sonnet-9-9")).isFalse();
    }


    @Test
    @DisplayName("목록에서 뺀 모델과 까닭을 읽고, 모르는 까닭이나 이름이 없는 항목만 건너뛴다")
    void readsOmittedModels() {
        String omitted = CLAUDE.replace("\"pluginSettings\":{}", "\"modelsRead\":true,\"omittedModels\":["
            + "{\"id\":\"text-1\",\"reason\":\"NO_IMAGE_INPUT\"},{\"id\":\"image-1\",\"reason\":\"NO_TEXT_OUTPUT\"},"
            + "{\"id\":\"new-1\",\"reason\":\"UNKNOWN\"},{\"id\":\"other-1\",\"reason\":\"LATER\"},{\"reason\":\"UNKNOWN\"}]");
        server.expect(requestTo(URL))
            .andRespond(withSuccess("{\"providers\":[" + omitted + "," + CLAUDE + "]}", MediaType.APPLICATION_JSON));

        List<ModelProviderDeclaration> providers = client.listProviders();

        assertThat(providers.get(0).omittedModels()).extracting(ModelProviderDeclaration.OmittedModel::id)
            .containsExactly("text-1", "image-1", "new-1");
        assertThat(providers.get(0).omission("text-1")).contains(ModelProviderDeclaration.ModelOmission.NO_IMAGE_INPUT);
        assertThat(providers.get(0).omission("other-1")).isEmpty();
        assertThat(providers.get(1).omittedModels()).isEmpty();
    }


    @ParameterizedTest(name = "{0} 은 {1}")
    @CsvSource({
        "claude-sonnet-5-6, Sonnet 5.6",
        "claude-haiku-4-5-20251001, Haiku 4.5",
        "claude-opus-6, Opus 6",
        "claude-3-5-sonnet-20241022, claude-3-5-sonnet-20241022",
        "claude-sonnet, claude-sonnet",
        "claude-sonnet-5-6[1m], claude-sonnet-5-6[1m]",
        "other-1-2, other-1-2"})
    @DisplayName("모델 id 로 읽기 쉬운 이름을 만들고, 버전 모양이 아니면 id 를 그대로 보인다")
    void makesModelLabel(String id, String label) {
        assertThat(declaration(new ModelProviderDeclaration.ModelCatalog(true, null, null, "claude-")).modelLabel(id)).isEqualTo(label);
    }


    @Test
    @DisplayName("이름 규칙이 없는 옛 선언은 목록에 적힌 이름을 쓰고, 목록에 없으면 id 를 보인다")
    void labelsWithoutPrefix() {
        assertThat(declaration(null).modelLabel("m1")).isEqualTo("모델 하나");
        assertThat(declaration(null).modelLabel("claude-sonnet-5-6")).isEqualTo("claude-sonnet-5-6");
        assertThat(declaration(null).modelLabel(null)).isNull();
    }


    private static ModelProviderDeclaration declaration(ModelProviderDeclaration.ModelCatalog catalog) {
        return new ModelProviderDeclaration("sub", "개인", "개인 구독", "sub-provider",
            List.of(new ModelProviderDeclaration.Model("m1", "모델 하나", List.of("low"))), List.of(), true, null, null, List.of(), catalog);
    }
}
