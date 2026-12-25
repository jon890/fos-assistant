package com.bifos.assistant.chat.modelchoice.application.dto;

import com.bifos.assistant.model.domain.type.ModelTier;
import java.util.List;

/**
 * 현재 요청자가 볼 수 있는 단계와 기본값이다.
 *
 * <p>{@code tiers}, {@code userDefaultTier}, {@code groupDefaultTier} 는 공용 범주의 값이라 범주를 모르는 옛 화면이 그대로 돈다.
 *
 * @param categories 그 대화에서 고를 수 있는 범주. 공용 범주가 맨 앞이다
 * @param selectedCategory 그 대화가 지금 도는 범주. null 이면 공용 범주다
 * @param sharedQuota 오늘 공용 계정으로 쓸 수 있는 양. 읽지 못했으면 null 이다
 */
public record ModelTierOptions(
    List<Tier> tiers,
    ModelTier userDefaultTier,
    ModelTier groupDefaultTier,
    boolean admin,
    List<Category> categories,
    String selectedCategory,
    SharedQuota sharedQuota) {

    public ModelTierOptions {
        categories = List.copyOf(categories);
    }


    public ModelTierOptions withSharedQuota(SharedQuota quota) {
        return new ModelTierOptions(tiers, userDefaultTier, groupDefaultTier, admin, categories, selectedCategory, quota);
    }


    /**
     * @param modelLabel 사용자에게 보일 모델 이름. 개인 구독 범주의 단계에만 있고, 없으면 화면이 {@code model} 을 그대로 보인다
     * @param reasoningEffort 모델이 있는데 null 이면 강도를 보내지 않는 단계다
     */
    public record Tier(
        ModelTier tier, String label, String provider, String model, String modelLabel, String reasoningEffort) {

        /** 보일 이름이 따로 없는 단계다. */
        public Tier(ModelTier tier, String label, String provider, String model, String reasoningEffort) {
            this(tier, label, provider, model, null, reasoningEffort);
        }
    }

    /**
     * 범주 하나다.
     *
     * @param id 선언 id. 공용 범주는 null 이다
     * @param name 범주 이름. 관리자가 공용 범주 이름을 정하지 않았으면 null 이고 화면이 {@code nameSource} 로 만든다
     * @param nameSource 공용 범주의 채운 첫 칸 provider. 개인 구독 범주는 null 이다
     * @param available 거짓이면 대화가 고른 범주를 토큰이 없어 쓸 수 없다. 다시 고를 수 없다
     * @param defaultTier 단계가 빈 대화가 이 범주에서 도는 단계. 채운 단계가 없으면 null 이다
     * @param tiers 채운 단계
     */
    public record Category(
        String id,
        String name,
        String nameSource,
        ModelCategoryKind kind,
        boolean available,
        ModelTier defaultTier,
        List<Tier> tiers) {

        public Category {
            tiers = List.copyOf(tiers);
        }
    }
}
