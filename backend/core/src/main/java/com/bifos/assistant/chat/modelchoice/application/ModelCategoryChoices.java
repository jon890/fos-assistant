package com.bifos.assistant.chat.modelchoice.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ModelSelectionMode;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryChoice;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryListing;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryUse;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelCategoryKind;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelTierOptions;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 범주 목록과 범주 고르기를 맡는다(Claude 구독 설계 「범주 고르기」).
 *
 * <p>공용 범주는 지금 단계표 그대로다. 개인 구독 범주는 {@link ModelCategoryAvailability} 가 쓸 수 있다고 판정한 것만 목록에 낸다.
 * 예외는 대화가 고른 범주를 토큰이 없어 쓸 수 없게 된 경우 하나다. 그 대화의 목록에만 「쓸 수 없음」 으로 남아 고른 상태를 보인다.
 */
@Service
@RequiredArgsConstructor
public class ModelCategoryChoices {

    private final ModelCategoryAvailability availability;


    /**
     * 그 대화에서 고를 수 있는 범주와 지금 도는 범주다.
     *
     * @param conversation 대화가 아직 없으면 null 이다. 그때는 {@code starting} 에서 시작한다
     * @param starting 고른 적이 없는 대화가 시작하는 범주({@link ModelTierService#startingChoice}). null 이면 공용 범주다
     * @param sharedTiers 공용 범주의 채운 단계. 부르는 쪽이 역할에 맞춰 provider 를 뺀 것이다
     * @param internal 개인 구독 범주의 단계에 provider 를 보일지
     */
    public CategoryListing listing(
        CurrentUser user,
        Agent agent,
        ModelSetting setting,
        Conversation conversation,
        String starting,
        List<ModelTierOptions.Tier> sharedTiers,
        boolean internal) {
        List<ModelTierOptions.Category> categories = new ArrayList<>();
        categories.add(new ModelTierOptions.Category(
            null,
            setting.sharedName(),
            setting.sharedName() == null ? nameSource(setting.tiers()) : null,
            ModelCategoryKind.SHARED,
            true,
            defaultTierOf(setting.tiers(), setting.defaultTier()),
            sharedTiers));
        boolean chosen = conversation != null && conversation.modelSelectionMode() == ModelSelectionMode.TIER;
        String stored = chosen ? conversation.modelCategory() : starting;
        String selected = null;
        for (Map.Entry<String, ModelSetting.PersonalCategory> entry : setting.personal().entrySet()) {
            String id = entry.getKey();
            CategoryUse use = availability.judge(user, agent, setting, id);
            boolean storedHere = id.equals(stored);
            boolean listed = use == CategoryUse.USABLE || (chosen && storedHere && use == CategoryUse.NOT_AUTHENTICATED);
            boolean unavailable = chosen && storedHere && use == CategoryUse.NO_CREDENTIAL;
            if (!listed && !unavailable) {
                continue;
            }
            ModelProviderDeclaration declaration = availability.declaration(id).orElse(null);
            String name = declaration == null ? id : declaration.categoryName();
            String provider = internal && declaration != null ? declaration.hermesProvider() : null;
            List<ModelSetting.Stop> tiers = entry.getValue().tiers();
            categories.add(new ModelTierOptions.Category(
                id,
                name,
                null,
                ModelCategoryKind.PERSONAL,
                listed,
                listed ? defaultTierOf(tiers, setting.defaultTier()) : null,
                listed ? filledViews(tiers, provider, declaration) : List.of()));
            if (storedHere) {
                selected = id;
            }
        }
        return new CategoryListing(categories, selected);
    }


    /**
     * 범주 고르기 요청이 대화와 사용자 기본에 저장할 범주와 단계를 정한다(설계 「범주 고르기」 의 저장 규칙 표).
     *
     * <p>지금 범주는 {@link #listing} 이 고른 상태로 보이는 범주다. 고른 적이 없는 대화는 쓸 수 있는 시작 범주이고, 관리자가 끈
     * 범주를 고른 대화는 공용 범주다. 범주를 그대로 두는 요청은 단계만 바꾼다. 개인 구독 범주에서 고른 단계는 채워져 있어야 한다. 공용 범주의 단계 검증은
     * 부르는 쪽이 지금 경로({@link ModelTierService#resolveTier})로 한다. 범주를 바꾸는 요청은 바꾼 범주에서 지금 단계가 채워져
     * 있으면 그 단계를, 비었으면 그 범주의 기본 단계를 저장한다. 공용 범주가 모두 비었으면 단계를 비운다.
     *
     * @param starting 고른 적이 없는 대화가 시작하는 범주({@link ModelTierService#startingChoice}). 그 대화의 지금 범주를 정하는 데 쓴다
     * @param categoryGiven 요청 본문에 범주가 있는가. 범주를 모르는 옛 화면은 범주 없이 보내고, 그때는 대화에 저장된 범주를 그대로
     * 둔다. 저장된 범주를 지금 쓸 수 없으면 거절한다
     * @param category 바꿀 범주. null 이면 공용 범주다
     * @param tier 요청의 단계. 범주를 그대로 둘 때는 있어야 한다
     * @throws ApiException {@code VALIDATION_FAILED}. 그 대화에서 쓸 수 없는 범주이거나 단계가 맞지 않을 때
     */
    public CategoryChoice choose(
        CurrentUser user,
        Agent agent,
        ModelSetting setting,
        Conversation conversation,
        String starting,
        boolean categoryGiven,
        String category,
        ModelTier tier) {
        String current = currentCategory(user, agent, setting, conversation, starting);
        // 옛 본문은 대화에 저장된 범주를 그대로 둔다. 배포 차례가 바뀌어도 범주가 지워지지 않게 한다
        boolean chosen = conversation.modelSelectionMode() == ModelSelectionMode.TIER;
        String target = categoryGiven ? category : chosen ? conversation.modelCategory() : current;
        boolean switching = !Objects.equals(target, current);
        if (!switching && tier == null) {
            throw invalid("a model tier is required when the category does not change");
        }
        List<ModelSetting.Stop> tiers;
        if (target == null) {
            tiers = setting.tiers();
        } else {
            CategoryUse use = availability.judge(user, agent, setting, target);
            // 고른 범주 안에서 단계만 바꿀 때는 profile 목록에 아직 인증됨이 아닌 범주도 받는다. 목록이 그 범주의 단계를 보이기 때문이다
            if (use != CategoryUse.USABLE && (switching || use != CategoryUse.NOT_AUTHENTICATED)) {
                throw invalid("the model category is unavailable in this conversation");
            }
            tiers = setting.personal().get(target).tiers();
        }
        boolean filled = tier != null && !tiers.get(tier.ordinal()).isEmpty();
        if (!switching) {
            if (target != null && !filled) {
                throw invalid("the selected model tier is empty in this category");
            }
            return new CategoryChoice(target, tier);
        }
        return new CategoryChoice(target, filled ? tier : defaultTierOf(tiers, setting.defaultTier()));
    }


    /** {@link #listing} 이 고른 상태로 보이는 범주다. null 이면 공용 범주다. */
    private String currentCategory(
        CurrentUser user, Agent agent, ModelSetting setting, Conversation conversation, String starting) {
        boolean chosen = conversation.modelSelectionMode() == ModelSelectionMode.TIER;
        String stored = chosen ? conversation.modelCategory() : starting;
        if (stored == null) {
            return null;
        }
        CategoryUse use = availability.judge(user, agent, setting, stored);
        boolean shown = use == CategoryUse.USABLE
            || (chosen && (use == CategoryUse.NOT_AUTHENTICATED || use == CategoryUse.NO_CREDENTIAL));
        return shown ? stored : null;
    }


    /**
     * 개인 구독 범주의 단계로 실제 요청 값을 만든다. 고른 단계가 비었으면 그 범주의 기본 단계로 돈다(스펙 DECISION18).
     *
     * <p>provider 는 선언의 Hermes provider 다. 관리자 설정에 그 범주의 칸이 하나도 없으면 부르지 않는다.
     */
    public static ResolvedModelTier personal(
        ModelSetting setting, ModelProviderDeclaration declaration, ModelTier tier) {
        List<ModelSetting.Stop> tiers = setting.personal().get(declaration.id()).tiers();
        ModelTier effective = tier != null && !tiers.get(tier.ordinal()).isEmpty()
            ? tier
            : defaultTierOf(tiers, setting.defaultTier());
        ModelSetting.Stop stop = tiers.get(effective.ordinal());
        return new ResolvedModelTier(
            ModelChoice.of(declaration.hermesProvider(), stop.model(), stop.reasoningEffort()), effective, declaration.id());
    }


    /** 범주의 기본 단계다. 그룹 기본 단계가 채워져 있으면 그것이고, 아니면 채운 첫 단계다. 채운 단계가 없으면 null 이다. */
    static ModelTier defaultTierOf(List<ModelSetting.Stop> tiers, ModelTier groupDefault) {
        if (groupDefault != null && !tiers.get(groupDefault.ordinal()).isEmpty()) {
            return groupDefault;
        }
        return tiers.stream().filter(stop -> !stop.isEmpty()).findFirst().map(ModelSetting.Stop::tier).orElse(null);
    }


    /** 공용 범주 이름을 만들 provider 다. 채운 첫 칸이 provider 를 비운 옛 정의이거나 모든 칸이 비었으면 null 이다. */
    private static String nameSource(List<ModelSetting.Stop> tiers) {
        return tiers.stream().filter(stop -> !stop.isEmpty()).findFirst().map(ModelSetting.Stop::provider).orElse(null);
    }


    /** @param declaration 모델 이름을 만들 선언. 없으면 null 이고 이름을 비운다 */
    private static List<ModelTierOptions.Tier> filledViews(
        List<ModelSetting.Stop> tiers, String provider, ModelProviderDeclaration declaration) {
        Function<ModelSetting.Stop, ModelTierOptions.Tier> view = stop -> new ModelTierOptions.Tier(
            stop.tier(), ModelTierService.labelOf(stop.tier()), provider, stop.model(),
            declaration == null ? null : declaration.modelLabel(stop.model()), stop.reasoningEffort());
        return tiers.stream().filter(stop -> !stop.isEmpty()).map(view).toList();
    }


    static ModelTierOptions.Tier view(ModelSetting.Stop definition, String defaultProvider) {
        if (definition.isEmpty()) {
            return nameOnly(definition);
        }
        return new ModelTierOptions.Tier(
            definition.tier(),
            ModelTierService.labelOf(definition.tier()),
            definition.provider() == null ? defaultProvider : definition.provider(),
            definition.model(),
            definition.reasoningEffort());
    }


    /** provider 를 뺀 단계다. {@code ADMIN} 이 아닌 요청자가 받는다. 모델과 effort 는 단계를 고르는 곳에 보인다. */
    static ModelTierOptions.Tier withoutProvider(ModelSetting.Stop definition) {
        return new ModelTierOptions.Tier(
            definition.tier(), ModelTierService.labelOf(definition.tier()), null, definition.model(), definition.reasoningEffort());
    }


    /** 단계와 이름만 담는다. mapping 이 빈 단계가 쓴다. */
    private static ModelTierOptions.Tier nameOnly(ModelSetting.Stop definition) {
        return new ModelTierOptions.Tier(definition.tier(), ModelTierService.labelOf(definition.tier()), null, null, null);
    }


    private static ApiException invalid(String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, message);
    }
}
