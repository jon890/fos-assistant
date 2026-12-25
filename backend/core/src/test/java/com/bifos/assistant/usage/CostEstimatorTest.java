package com.bifos.assistant.usage;

import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.pricing.application.CostEstimator;
import com.bifos.assistant.usage.pricing.domain.CatalogPrice;
import com.bifos.assistant.usage.pricing.domain.EstimatedCost;
import com.bifos.assistant.usage.pricing.domain.ExecutionCost;
import com.bifos.assistant.usage.pricing.domain.ModelPrice;
import com.bifos.assistant.usage.pricing.domain.PriceCatalog;
import com.bifos.assistant.usage.pricing.infra.ModelsDevPriceCatalog;
import com.bifos.assistant.usage.pricing.config.PricingProperties;
import java.time.Clock;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * 구독제로 돌고 있어도 화면이 금액을 보이려면 이 환산이 맞아야 한다.
 *
 * <p>표본 카탈로그는 models.dev 가 내려 주는 모양을 줄인 것이다. {@code example-model} 항목은
 * 실제 단가와 구간을 사용하되 모델 이름은 자리표시자로 바꿨다.
 */
class CostEstimatorTest {

    private static final String CODEX_PROVIDER = "openai-codex";

    private static Path catalogFile;
    private static CostEstimator estimator;


    private static LiveProperties<PricingProperties> pricing(String catalogPath) {
        return LiveProperties.fixed(PricingProperties.class, new PricingProperties(catalogPath));
    }


    @BeforeAll
    static void loadCatalog() throws IOException {
        // testFixtures 는 jar 로 올라가 file URI 가 아니다. 수정 시각을 박으려면 파일로 복사한다.
        catalogFile = Files.createTempFile("models-dev-sample", ".json");
        catalogFile.toFile().deleteOnExit();
        try (InputStream in = CostEstimatorTest.class.getResourceAsStream("/pricing/models-dev-sample.json")) {
            Files.copy(in, catalogFile, StandardCopyOption.REPLACE_EXISTING);
        }
        // pricing_version 은 파일의 수정 시각에서 나온다. 검사에서 그 날짜를 못 박는다.
        Files.setLastModifiedTime(catalogFile, FileTime.from(Instant.parse("2026-09-17T04:00:00Z")));
        estimator = new CostEstimator(new ModelsDevPriceCatalog(pricing(catalogFile.toString())));
    }


    @Test
    @DisplayName("카탈로그에서 가격을 찾아 금액을 계산한다")
    void calculatesAmountByFindingPriceInCatalog() {
        // 입력 1000 × 5 + 출력 500 × 30 = 20000 마이크로 달러
        EstimatedCost cost = estimator.estimate("openai", "example-model", usage(1000L, null, 500L));

        assertThat(cost.micros()).isEqualTo(20_000L);
        assertThat(cost.currency()).isEqualTo("USD");
        assertThat(cost.pricingVersion()).isEqualTo("models.dev@2026-09-17");
    }


    @Test
    @DisplayName("캐시된 입력은 캐시 단가로 세고 나머지만 입력 단가로 센다")
    void countsCachedInputAtCacheRateAndOnlyRestAtInputRate() {
        // 입력 1000 중 800 이 캐시다. 200 × 5 + 800 × 0.5 + 500 × 30 = 16400
        EstimatedCost cost = estimator.estimate("openai", "example-model", usage(1000L, 800L, 500L));

        assertThat(cost.micros()).isEqualTo(16_400L);
    }


    @Test
    @DisplayName("캐시 단가가 없는 모델은 캐시 토큰도 입력 단가로 센다")
    void countsCacheTokensAtInputRateForModelWithoutCacheRate() {
        // 할인한다는 근거가 없으므로 공짜로 떨어뜨리지 않는다. 1000 × 2 + 100 × 8 = 2800
        EstimatedCost cost = estimator.estimate("openai", "gpt-flat", usage(1000L, 400L, 100L));

        assertThat(cost.micros()).isEqualTo(2_800L);
    }


    @Test
    @DisplayName("구간 경계를 넘으면 그 구간의 단가를 쓴다")
    void usesTierRateOnceTierBoundaryIsExceeded() {
        // 경계는 272000 이다. 300000 × 10 + 1000 × 45 = 3045000
        EstimatedCost cost = estimator.estimate("openai", "example-model", usage(300_000L, null, 1_000L));

        assertThat(cost.micros()).isEqualTo(3_045_000L);
    }


    @Test
    @DisplayName("호출을 나눠 주면 호출마다 캐시 할인을 적용해 더하고, 캐시 양을 모르는 호출은 일반 입력 단가로 센다")
    void addsUpCallsWithTheirOwnCacheDiscount() {
        // 첫 호출 1000 × 5 + 100 × 30 = 8000, 둘째 200 × 5 + 1800 × 0.5 + 50 × 30 = 3400, 셋째 2000 × 5 + 10 × 30 = 10300
        ExecutionCost cost = estimator.estimate(
            "openai", "example-model",
            List.of(usage(1_000L, 0L, 100L), usage(2_000L, 1_800L, 50L), usage(2_000L, null, 10L)),
            CostMode.API);

        assertThat(cost.estimatedMicros()).isEqualTo(21_700L);
        assertThat(cost.actualMicros()).isEqualTo(21_700L);
        assertThat(cost.pricingVersion()).isEqualTo("models.dev@2026-09-17");
    }


    @Test
    @DisplayName("구간은 호출마다의 입력으로 골라, 합쳐야 경계를 넘는 호출들은 기본 단가로 센다")
    void choosesTierPerCall() {
        // 200000 × 5 씩 두 번 = 2000000. 합쳐 고르면 400000 × 10 = 4000000 이 된다
        ExecutionCost below = estimator.estimate(
            "openai", "example-model", List.of(usage(200_000L, null, 0L), usage(200_000L, null, 0L)), CostMode.API);
        // 경계를 넘은 호출만 비싸다. 300000 × 10 + 100000 × 5 = 3500000
        ExecutionCost oneAbove = estimator.estimate(
            "openai", "example-model", List.of(usage(300_000L, null, 0L), usage(100_000L, null, 0L)), CostMode.API);

        assertThat(below.estimatedMicros()).isEqualTo(2_000_000L);
        assertThat(oneAbove.estimatedMicros()).isEqualTo(3_500_000L);
    }


    @Test
    @DisplayName("사용량을 보고하지 않은 호출은 건너뛰고, 셀 호출이 없으면 금액이 비어 있다")
    void skipsCallsWithoutUsage() {
        ExecutionCost cost = estimator.estimate(
            "openai", "example-model", List.of(usage(null, null, null), usage(1_000L, null, 500L)), CostMode.API);

        assertThat(cost.estimatedMicros()).isEqualTo(20_000L);
        assertThat(estimator.estimate("openai", "example-model", List.of(usage(null, null, 5L)), CostMode.API).isKnown()).isFalse();
        assertThat(estimator.estimate("openai", "example-model", List.<TokenUsage>of(), CostMode.API).isKnown()).isFalse();
    }


    @Test
    @DisplayName("구간 경계와 같으면 아직 기본 단가를 쓴다")
    void stillUsesBaseRateWhenEqualToTierBoundary() {
        // 272000 × 5 = 1360000. 경계를 넘을 때만 올라간다
        EstimatedCost cost = estimator.estimate("openai", "example-model", usage(272_000L, null, 0L));

        assertThat(cost.micros()).isEqualTo(1_360_000L);
    }


    @Test
    @DisplayName("경계값을 적지 않은 옛 항목은 20만 토큰을 경계로 본다")
    void oldEntryWithoutBoundaryTreatsTwoHundredThousandTokensAsBoundary() {
        // gpt-legacy-band 는 context_over_200k 만 적어 두었다. 250000 × 6 + 10 × 12 = 1500120
        EstimatedCost cost = estimator.estimate("openai", "gpt-legacy-band", usage(250_000L, null, 10L));

        assertThat(cost.micros()).isEqualTo(1_500_120L);
    }


    @Test
    @DisplayName("provider 별칭이 동작한다")
    void providerAliasWorks() {
        // 바인딩은 openai-codex 를 적지만 카탈로그는 그 모델을 openai 아래에 둔다
        EstimatedCost aliased = estimator.estimate(CODEX_PROVIDER, "example-model", usage(1000L, null, 500L));

        assertThat(aliased.micros()).isEqualTo(20_000L);
        assertThat(aliased).isEqualTo(estimator.estimate("openai", "example-model", usage(1000L, null, 500L)));
    }


    @Test
    @DisplayName("별칭에 없는 provider 는 그 이름 그대로 찾는다")
    void providerNotInAliasIsLookedUpByItsOwnName() {
        EstimatedCost cost = estimator.estimate("anthropic", "example-model-large", usage(100L, null, 10L));

        assertThat(cost.micros()).isEqualTo(2_250L);
    }


    @Test
    @DisplayName("가격을 찾지 못하면 금액이 비어 있다")
    void amountIsEmptyWhenPriceIsNotFound() {
        EstimatedCost unknownModel = estimator.estimate("openai", "gpt-does-not-exist", usage(1000L, null, 500L));
        EstimatedCost unknownProvider = estimator.estimate("some-vendor", "example-model", usage(1000L, null, 500L));
        EstimatedCost noRates = estimator.estimate("openai", "gpt-free-tool", usage(1000L, null, 500L));

        assertThat(unknownModel).isEqualTo(EstimatedCost.unknown());
        assertThat(unknownProvider).isEqualTo(EstimatedCost.unknown());
        assertThat(noRates).isEqualTo(EstimatedCost.unknown());
        assertThat(unknownModel.micros()).isNull();
        assertThat(unknownModel.pricingVersion()).isNull();
    }


    @Test
    @DisplayName("토큰을 하나도 보고하지 않은 실행은 금액이 비어 있다")
    void amountIsEmptyForRunThatReportedNoTokens() {
        assertThat(estimator.estimate("openai", "example-model", TokenUsage.empty()))
            .isEqualTo(EstimatedCost.unknown());
    }


    @Test
    @DisplayName("카탈로그가 없으면 기동을 막지 않고 금액만 비워 둔다")
    void leavesOnlyAmountEmptyWithoutBlockingStartupWhenNoCatalog() {
        CostEstimator noCatalog = new CostEstimator(new ModelsDevPriceCatalog(pricing("/tmp/no-such-catalog.json")));
        CostEstimator notConfigured = new CostEstimator(new ModelsDevPriceCatalog(pricing("")));

        assertThat(noCatalog.estimate("openai", "example-model", usage(1000L, null, 500L)))
            .isEqualTo(EstimatedCost.unknown());
        assertThat(notConfigured.estimate("openai", "example-model", usage(1000L, null, 500L)))
            .isEqualTo(EstimatedCost.unknown());
    }


    @Test
    @DisplayName("API 경로는 환산액과 실제 청구액이 같다")
    void apiPathConvertedAmountEqualsActualBilledAmount() {
        ExecutionCost cost = estimator.estimate("openai", "example-model", usage(1000L, null, 500L), CostMode.API);

        assertThat(cost.estimatedMicros()).isEqualTo(20_000L);
        assertThat(cost.actualMicros()).isEqualTo(20_000L);
        assertThat(cost.currency()).isEqualTo("USD");
        assertThat(cost.pricingVersion()).isEqualTo("models.dev@2026-09-17");
    }


    @Test
    @DisplayName("구독 경로는 환산액은 있고 실제 청구액은 비어 있다")
    void subscriptionPathHasConvertedAmountAndEmptyActualBilledAmount() {
        ExecutionCost cost = estimator.estimate("openai", "example-model", usage(1000L, null, 500L), CostMode.SUBSCRIPTION);

        assertThat(cost.estimatedMicros()).isEqualTo(20_000L);
        assertThat(cost.actualMicros()).isNull();
    }


    @Test
    @DisplayName("가격표에 없는 모델은 cost mode 와 무관하게 둘 다 비어 있다")
    void modelNotInPriceTableGivesBothEmptyRegardlessOfCostMode() {
        ExecutionCost apiCost = estimator.estimate("openai", "gpt-does-not-exist", usage(1000L, null, 500L), CostMode.API);
        ExecutionCost subscriptionCost = estimator.estimate("openai", "gpt-does-not-exist", usage(1000L, null, 500L), CostMode.SUBSCRIPTION);

        assertThat(apiCost).isEqualTo(ExecutionCost.unknown());
        assertThat(subscriptionCost).isEqualTo(ExecutionCost.unknown());
        assertThat(apiCost.estimatedMicros()).isNull();
        assertThat(apiCost.actualMicros()).isNull();
    }


    @Test
    @DisplayName("금액에는 그 가격을 찾은 가격표의 버전을 적는다")
    void amountRecordsVersionOfPriceTableThatFoundThePrice() {
        // 조회한 뒤 가격표가 다시 읽혀 버전이 바뀐 상황이다. 금액에는 가격을 찾은 쪽의 버전이 붙어야 한다.
        ModelPrice price = new ModelPrice(new BigDecimal("5"), new BigDecimal("30"), null, List.of());
        PriceCatalog reloadedBetween = new PriceCatalog() {
            @Override
            public Optional<CatalogPrice> find(String provider, String model) {
                return Optional.of(new CatalogPrice(price, "models.dev@2026-09-17"));
            }


            @Override
            public String version() {
                return "models.dev@2026-09-28";
            }


            @Override
            public boolean isAvailable() {
                return true;
            }
        };

        EstimatedCost cost = new CostEstimator(reloadedBetween).estimate("openai", "m", usage(1000L, null, 500L));

        assertThat(cost.pricingVersion()).isEqualTo("models.dev@2026-09-17");
    }


    @Test
    @DisplayName("모델 이름이 같아도 provider 별 가격을 쓰고 모르는 provider 는 금액을 비운다")
    void pricesSameModelSeparatelyForEachProvider() {
        PriceCatalog catalog = mock(PriceCatalog.class);
        when(catalog.find("provider-a", "shared-model"))
            .thenReturn(Optional.of(new CatalogPrice(
                new ModelPrice(new BigDecimal("2"), new BigDecimal("8"), null, List.of()), "a@1")));
        when(catalog.find("provider-b", "shared-model"))
            .thenReturn(Optional.of(new CatalogPrice(
                new ModelPrice(new BigDecimal("5"), new BigDecimal("30"), null, List.of()), "b@1")));
        CostEstimator costs = new CostEstimator(catalog);
        TokenUsage tokens = usage(1000L, null, 500L);

        assertThat(costs.estimate("provider-a", "shared-model", tokens).micros())
            .isEqualTo(6_000L);
        assertThat(costs.estimate("provider-b", "shared-model", tokens).micros())
            .isEqualTo(20_000L);
        assertThat(costs.estimate("provider-b", "shared-model", tokens).pricingVersion())
            .isEqualTo("b@1");
        assertThat(costs.estimate("provider-c", "shared-model", tokens)).isEqualTo(EstimatedCost.unknown());
    }


    @ParameterizedTest
    @CsvSource({"120, , ,", ", , 40,", ", , , 160", "120, , , 160"})
    @DisplayName("입력이나 출력 토큰이 누락되면 합계가 있어도 금액을 미확인으로 둔다")
    void leavesCostUnknownWhenRequiredTokensAreMissing(Long input, Long cached, Long output, Long total) {
        TokenUsage tokens = new TokenUsage(input, cached, output, total);

        assertThat(estimator.estimate("openai", "example-model", tokens)).isEqualTo(EstimatedCost.unknown());
        for (CostMode mode : CostMode.values()) {
            assertThat(estimator.estimate("openai", "example-model", tokens, mode))
                .isEqualTo(ExecutionCost.unknown());
        }
    }


    @ParameterizedTest
    @CsvSource({"120, 0, 600", "0, 40, 1200"})
    @DisplayName("명시적인 입력 또는 출력 0은 누락과 구분해 환산한다")
    void pricesExplicitZeroTokens(long input, long output, long expectedMicros) {
        assertThat(estimator.estimate("openai", "example-model", usage(input, null, output)).micros())
            .isEqualTo(expectedMicros);
    }


    private static TokenUsage usage(Long input, Long cached, Long output) {
        long total = (input == null ? 0 : input) + (output == null ? 0 : output);
        return new TokenUsage(input, cached, output, total);
    }


    @Test
    @DisplayName("개인 구독 provider 의 실행은 에이전트가 API 방식이어도 청구액이 비고 선언의 가격 이름과 꼬리 뗀 모델로 찾는다")
    void personalSubscriptionProviderIsPricedAsSubscriptionThroughDeclarationAlias() {
        PriceCatalog catalog = mock(PriceCatalog.class);
        when(catalog.find("anthropic", "claude-sonnet-x"))
            .thenReturn(Optional.of(new CatalogPrice(
                new ModelPrice(new BigDecimal("3"), new BigDecimal("15"), null, List.of()), "models.dev@1")));
        ModelProviderDeclaration declaration = new ModelProviderDeclaration(
            "personal-sub", "Personal", "개인 구독", "personal-hermes",
            List.of(new ModelProviderDeclaration.Model("sonnet", "Sonnet", List.of("low"))), List.of(), true, null,
            new ModelProviderDeclaration.Pricing("anthropic", List.of("[1m]")), List.of());
        CostEstimator costs = new CostEstimator(
            catalog, new ModelProviderDeclarations(() -> List.of(declaration), Clock.systemUTC()));
        TokenUsage tokens = usage(1000L, null, 500L);

        // 1000 × 3 + 500 × 15 = 10500
        ExecutionCost personal = costs.estimate("personal-hermes", "claude-sonnet-x[1m]", tokens, CostMode.API);
        assertThat(personal).isEqualTo(new ExecutionCost(10_500L, null, "USD", "models.dev@1"));
        assertThat(costs.estimate("personal-hermes", "unknown-model", tokens, CostMode.API))
            .isEqualTo(ExecutionCost.unknown());
        // 공용 provider 는 지금처럼 에이전트의 비용 방식이고 이름을 바꾸지 않는다
        assertThat(costs.estimate("anthropic", "claude-sonnet-x[1m]", tokens, CostMode.API)).isEqualTo(ExecutionCost.unknown());
        assertThat(costs.estimate("anthropic", "claude-sonnet-x", tokens, CostMode.API).actualMicros()).isEqualTo(10_500L);
    }


    @Test
    @DisplayName("가격이 없거나 빈 가격만 있는 모델을 받은 순서로 골라내고, 0원으로 적힌 모델은 가격을 아는 것으로 본다")
    void listsOnlyUnpricedModels() {
        assertThat(estimator.unpricedModels("openai", List.of("no-such-model", "example-model", "gpt-free-tool", "gpt-zero")))
            .contains(List.of("no-such-model", "gpt-free-tool"));
    }


    @Test
    @DisplayName("가격표를 읽지 못했으면 모든 모델을 모른다고 하지 않고 판단할 수 없다고 답한다")
    void unavailableCatalogIsNotJudged() {
        CostEstimator costs = new CostEstimator(new ModelsDevPriceCatalog(pricing(null)));

        assertThat(costs.unpricedModels("openai", List.of("example-model"))).isEmpty();
    }


    @Test
    @DisplayName("개인 구독 provider 는 선언의 가격 이름으로 찾고, 선언에 가격이 없으면 가격을 모르는 모델이다")
    void personalWithoutPricingIsUnpriced() {
        PriceCatalog catalog = mock(PriceCatalog.class);
        when(catalog.isAvailable()).thenReturn(true);
        when(catalog.find("anthropic", "claude-sonnet-x"))
            .thenReturn(Optional.of(new CatalogPrice(new ModelPrice(new BigDecimal("3"), new BigDecimal("15"), null, List.of()), "models.dev@1")));
        List<String> models = List.of("claude-sonnet-x");

        assertThat(personalCosts(catalog, new ModelProviderDeclaration.Pricing("anthropic", List.of())).unpricedModels("personal-hermes", models))
            .contains(List.of());
        assertThat(personalCosts(catalog, null).unpricedModels("personal-hermes", models)).contains(models);
    }


    private static CostEstimator personalCosts(PriceCatalog catalog, ModelProviderDeclaration.Pricing pricing) {
        ModelProviderDeclaration declaration = new ModelProviderDeclaration(
            "personal-sub", "Personal", "개인 구독", "personal-hermes",
            List.of(new ModelProviderDeclaration.Model("sonnet", "Sonnet", List.of("low"))), List.of(), true, null, pricing, List.of());
        return new CostEstimator(catalog, new ModelProviderDeclarations(() -> List.of(declaration), Clock.systemUTC()));
    }
}
