package com.bifos.assistant.usage.pricing.application;

import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.usage.pricing.domain.CatalogPrice;
import com.bifos.assistant.usage.pricing.domain.EstimatedCost;
import com.bifos.assistant.usage.pricing.domain.ExecutionCost;
import com.bifos.assistant.usage.pricing.domain.ModelPrice;
import com.bifos.assistant.usage.pricing.domain.PriceCatalog;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 실행 한 번의 토큰 수를 공개된 API 가격으로 환산한다.
 *
 * <p>조회할 때가 아니라 실행이 끝나는 시점에 계산하고, 쓴 가격표를 금액과 함께 저장한다. 그래야 나중에
 * 가격이 바뀌어도 지난달 합계가 달라지지 않는다.
 *
 * <p>provider 가 개인 구독 선언의 provider 면 에이전트의 비용 방식과 상관없이 구독으로 적고, 선언의 가격 이름과 꼬리를 뗀 모델로
 * 가격을 찾는다(Claude 구독 설계 「비용 기록」).
 */
@Service
public class CostEstimator {

    private static final String CURRENCY = "USD";

    private final PriceCatalog catalog;

    /** 개인 구독 선언이다. 선언 없이 만든 추정기(검사)는 모든 provider 를 공용으로 본다. */
    private final ModelProviderDeclarations declarations;


    public CostEstimator(PriceCatalog catalog) {
        this(catalog, null);
    }


    @Autowired
    public CostEstimator(PriceCatalog catalog, ModelProviderDeclarations declarations) {
        this.catalog = catalog;
        this.declarations = declarations;
    }


    public EstimatedCost estimate(String provider, String model, TokenUsage usage) {
        if (usage == null || usage.inputTokens() == null || usage.outputTokens() == null) {
            return EstimatedCost.unknown();
        }
        String priceProvider = provider;
        String priceModel = model;
        Optional<ModelProviderDeclaration> personal = personal(provider);
        if (personal.isPresent()) {
            ModelProviderDeclaration.Pricing pricing = personal.get().pricing();
            if (pricing == null) {
                return EstimatedCost.unknown();
            }
            priceProvider = pricing.provider();
            priceModel = pricing.priceModel(model);
        }
        Optional<CatalogPrice> found = catalog.find(priceProvider, priceModel);
        if (found.isEmpty() || found.get().price().isUnusable()) {
            return EstimatedCost.unknown();
        }

        long inputTokens = nonNegative(usage.inputTokens());
        long cachedTokens = nonNegative(usage.cachedInputTokens());
        long outputTokens = nonNegative(usage.outputTokens());
        if (inputTokens == 0 && outputTokens == 0) {
            return EstimatedCost.unknown();
        }

        ModelPrice price = found.get().price().atContextSize(inputTokens);

        // 우리가 읽는 provider 는 캐시된 토큰 수를 입력 토큰 수 안에 넣어 보고한다. 그래서 입력 단가로
        // 세는 것은 입력에서 캐시를 뺀 나머지다. 캐시 토큰을 보고하지 않는 provider 는 입력 전체가
        // 그대로 남는데, 그것이 의도한 결과다.
        long uncachedTokens = Math.max(0, inputTokens - cachedTokens);
        long cachedCharged = Math.min(inputTokens, cachedTokens);

        // 카탈로그에 캐시 단가가 없는 모델은 캐시 읽기를 할인한다는 근거가 없다. 그래서 그 토큰도 입력
        // 단가로 센다. 공짜로 떨어뜨리지 않는다.
        BigDecimal cacheRate = price.cacheReadUsdPerMillion() == null ? price.inputUsdPerMillion() : price.cacheReadUsdPerMillion();

        BigDecimal micros = ModelPrice.microsFor(uncachedTokens, price.inputUsdPerMillion())
            .add(ModelPrice.microsFor(cachedCharged, cacheRate))
            .add(ModelPrice.microsFor(outputTokens, price.outputUsdPerMillion()));

        return new EstimatedCost(
            micros.setScale(0, RoundingMode.HALF_UP).longValueExact(),
            CURRENCY,
            found.get().version());
    }


    /**
     * 환산액과 실제 청구액을 함께 낸다.
     *
     * <p>구독 경로는 실제 청구액이 비어 있다. 그 금액이 실제로 빠져나가지 않기 때문이다.
     */
    public ExecutionCost estimate(String provider, String model, TokenUsage usage, CostMode costMode) {
        boolean personal = personal(provider).isPresent();
        CostMode mode = personal ? CostMode.SUBSCRIPTION : null;
        EstimatedCost estimated = estimate(provider, model, usage);
        if (!estimated.isKnown()) {
            return personal ? new ExecutionCost(null, null, null, null, mode) : ExecutionCost.unknown();
        }
        Long actualMicros = costMode == CostMode.API && !personal ? estimated.micros() : null;
        return new ExecutionCost(estimated.micros(), actualMicros, estimated.currency(), estimated.pricingVersion(), mode);
    }


    private Optional<ModelProviderDeclaration> personal(String provider) {
        return declarations == null ? Optional.empty() : declarations.byHermesProvider(provider);
    }


    private static long nonNegative(Long value) {
        return value == null || value < 0 ? 0 : value;
    }
}
