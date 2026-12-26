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
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 실행 한 번이나 그 안의 모델 호출들의 토큰 수를 공개된 API 가격으로 환산한다.
 *
 * <p>조회할 때가 아니라 실행을 정산할 때 계산하고, 쓴 가격표를 금액과 함께 저장한다. 그래야 나중에
 * 가격이 바뀌어도 지난달 합계가 달라지지 않는다. 어느 사용량으로 언제 셀지는 {@code ExecutionCostSettlement} 가 정한다.
 *
 * <p>provider 가 개인 구독 선언의 provider 면 에이전트의 비용 방식과 상관없이 실제 청구액을 비우고, 선언의 가격 이름과 꼬리를 뗀 모델로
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
        return usage == null ? EstimatedCost.unknown() : estimate(provider, model, List.of(usage));
    }


    /**
     * 모델 호출마다 구간과 캐시 단가를 따로 골라 더한다. 가격표는 한 번만 읽고 반올림도 합에서 한 번만 한다.
     *
     * <p>입력이나 출력을 보고하지 않은 호출은 건너뛴다. 셀 호출이 없으면 금액은 비어 있다.
     */
    private EstimatedCost estimate(String provider, String model, List<TokenUsage> calls) {
        List<TokenUsage> counted = calls.stream().filter(CostEstimator::hasTokens).toList();
        if (counted.isEmpty()) {
            return EstimatedCost.unknown();
        }
        Optional<CatalogPrice> found = priceOf(provider, model);
        if (found.isEmpty()) {
            return EstimatedCost.unknown();
        }

        ModelPrice price = found.get().price();
        BigDecimal micros = counted.stream().map(call -> microsOf(price, call)).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new EstimatedCost(
            micros.setScale(0, RoundingMode.HALF_UP).longValueExact(),
            CURRENCY,
            found.get().version());
    }


    /**
     * 모델 가운데 가격을 몰라 금액을 낼 수 없는 것을 받은 순서로 낸다. 그 모델의 실행은 하루 한도에서 0원으로 센다.
     *
     * <p>가격표를 읽지 못했으면 비어 있다. 모든 모델의 가격을 모른다는 뜻이 아니라 판단할 수 없다는 뜻이다.
     */
    public Optional<List<String>> unpricedModels(String provider, List<String> models) {
        if (!catalog.isAvailable()) {
            return Optional.empty();
        }
        return Optional.of(models.stream().filter(model -> priceOf(provider, model).isEmpty()).toList());
    }


    /** 금액을 셀 수 있는 가격이다. 개인 구독 provider 는 선언의 가격 이름으로 찾는다. */
    private Optional<CatalogPrice> priceOf(String provider, String model) {
        String priceProvider = provider;
        String priceModel = model;
        Optional<ModelProviderDeclaration> personal = personal(provider);
        if (personal.isPresent()) {
            ModelProviderDeclaration.Pricing pricing = personal.get().pricing();
            if (pricing == null) {
                return Optional.empty();
            }
            priceProvider = pricing.provider();
            priceModel = pricing.priceModel(model);
        }
        return catalog.find(priceProvider, priceModel).filter(found -> !found.price().isUnusable());
    }


    /** 호출 하나의 금액이다. 구간은 그 호출의 입력으로 고른다. */
    private static BigDecimal microsOf(ModelPrice listed, TokenUsage call) {
        long inputTokens = nonNegative(call.inputTokens());
        long cachedTokens = nonNegative(call.cachedInputTokens());
        ModelPrice price = listed.atContextSize(inputTokens);

        // 우리가 읽는 provider 는 캐시된 토큰 수를 입력 토큰 수 안에 넣어 보고한다. 그래서 입력 단가로
        // 세는 것은 입력에서 캐시를 뺀 나머지다. 캐시 토큰을 보고하지 않는 provider 는 입력 전체가
        // 그대로 남는데, 그것이 의도한 결과다.
        long uncachedTokens = Math.max(0, inputTokens - cachedTokens);
        long cachedCharged = Math.min(inputTokens, cachedTokens);

        // 카탈로그에 캐시 단가가 없는 모델은 캐시 읽기를 할인한다는 근거가 없다. 그래서 그 토큰도 입력
        // 단가로 센다. 공짜로 떨어뜨리지 않는다.
        BigDecimal cacheRate = price.cacheReadUsdPerMillion() == null ? price.inputUsdPerMillion() : price.cacheReadUsdPerMillion();

        return ModelPrice.microsFor(uncachedTokens, price.inputUsdPerMillion())
            .add(ModelPrice.microsFor(cachedCharged, cacheRate))
            .add(ModelPrice.microsFor(nonNegative(call.outputTokens()), price.outputUsdPerMillion()));
    }


    /**
     * 환산액과 실제 청구액을 함께 낸다.
     *
     * <p>구독 경로는 실제 청구액이 비어 있다. 그 금액이 실제로 빠져나가지 않기 때문이다.
     */
    public ExecutionCost estimate(String provider, String model, TokenUsage usage, CostMode costMode) {
        return usage == null ? ExecutionCost.unknown() : estimate(provider, model, List.of(usage), costMode);
    }


    /** 모델 호출마다 환산한 합으로 환산액과 실제 청구액을 함께 낸다. */
    public ExecutionCost estimate(String provider, String model, List<TokenUsage> calls, CostMode costMode) {
        // 개인 구독 provider 의 실행은 에이전트가 API 방식이어도 실제 청구액이 없다
        boolean personal = personal(provider).isPresent();
        EstimatedCost estimated = estimate(provider, model, calls);
        if (!estimated.isKnown()) {
            return ExecutionCost.unknown();
        }
        Long actualMicros = costMode == CostMode.API && !personal ? estimated.micros() : null;
        return new ExecutionCost(estimated.micros(), actualMicros, estimated.currency(), estimated.pricingVersion());
    }


    private Optional<ModelProviderDeclaration> personal(String provider) {
        return declarations == null ? Optional.empty() : declarations.byHermesProvider(provider);
    }


    /** 입력과 출력을 모두 보고했고 둘 다 0 은 아닌가. */
    private static boolean hasTokens(TokenUsage call) {
        return call.inputTokens() != null && call.outputTokens() != null
            && (nonNegative(call.inputTokens()) > 0 || nonNegative(call.outputTokens()) > 0);
    }


    private static long nonNegative(Long value) {
        return value == null || value < 0 ? 0 : value;
    }
}
