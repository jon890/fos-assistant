package com.bifos.assistant.chat.modelchoice.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.conversation.application.dto.AcceptedAccount;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryChoice;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryUse;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.chat.modelchoice.application.dto.OfferedTiers;
import com.bifos.assistant.chat.modelchoice.application.dto.PickedTier;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Arrays;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 비서가 일을 맡기며 고른 모델 단계를 다룬다(docs/features/agent/multi-task-card/design.md 의 「맡길 때 고르는 모델 단계」).
 *
 * <p>어느 단계가 일에 맞는지는 비서가 정한다. 여기서는 그 단계가 있는지만 본다. 범주는 부모 실행의 것이고 고를 수 없다. 맡은 에이전트가 그 범주를 쓸 수
 * 없으면 고르지 않은 맡김과 같이 공용 범주의 같은 단계다. 빈 단계나 없는 이름은 다른 단계로 바꾸지 않고 고를 수 있는 단계를 담아 거절한다.
 *
 * <p>평가가 모델을 고정한 대화는 고른 단계와 상관없이 그 모델로 돌므로 단계가 비었는지 보지 않는다.
 */
@Service
@RequiredArgsConstructor
public class DelegatedModelTiers {

    private final ModelSettingStore settings;
    private final ModelTierService modelTiers;
    private final ModelCategoryAvailability availability;
    private final EvaluationModelPins pins;
    private final AgentExecutionRepository executions;
    private final ConversationRepository conversations;


    /**
     * 이 turn 이 맡길 때 고를 수 있는 단계와 이 turn 이 도는 단계다. 지시문에 넣는다. 모델을 고정한 대화면 비었다.
     *
     * @param followsConversation 대화의 범주와 단계로 도는 turn 인가. 거짓이면 사용자 기본 범주로 도는 자동 turn 이다
     * @param tier 예약 작업에 정해 둔 단계. 없으면 null
     */
    @Transactional(readOnly = true)
    public OfferedTiers offeredIn(CurrentUser user, Conversation conversation, Agent agent, boolean followsConversation, ModelTier tier) {
        if (pins.find(conversation.id()).isPresent()) {
            return new OfferedTiers(null, List.of());
        }
        CategoryChoice running = followsConversation
            ? modelTiers.turnChoice(user, conversation, agent)
            : modelTiers.automaticChoice(user, conversation, agent, tier);
        return offered(settings.read(user.groupId()), running.category(), running.tier());
    }


    /** 이어 하기 turn 이 맡길 때 고를 수 있는 단계다. 범주는 원래 실행의 것이다. */
    @Transactional(readOnly = true)
    public OfferedTiers offeredIn(CurrentUser user, Conversation conversation, CategoryChoice followed) {
        ModelSetting setting = settings.read(user.groupId());
        if (pins.find(conversation.id()).isPresent() || followed.category() != null && setting.personal().get(followed.category()) == null) {
            return new OfferedTiers(null, List.of());
        }
        return offered(setting, followed.category(), followed.tier());
    }


    /** 맡기며 고른 단계가 그 범주에서 비었으면 {@code MODEL_NOT_CONFIGURED} 로 거절한다. 없어진 범주는 {@link ModelTierService#resolveFollowed} 가 거절한다. */
    public void requireFilled(CurrentUser user, CategoryChoice picked) {
        ModelSetting setting = settings.read(user.groupId());
        if (picked.category() == null || setting.personal().containsKey(picked.category())) {
            requireFilled(setting, picked.category(), picked.tier());
        }
    }


    private static void requireFilled(ModelSetting setting, String category, ModelTier tier) {
        if (tiersOf(setting, category).get(tier.ordinal()).isEmpty()) {
            throw new ApiException(ErrorCode.MODEL_NOT_CONFIGURED, "the model tier picked for the delegated run is empty");
        }
    }


    /**
     * 사람이 시킨 일을 받을 때 그 일이 쓸 계정을 정한다. 지금 바로 시작하면 돌 범주와 같다. 부르는 쪽이 하위 작업 줄에 적어 시작과 결과가 이 계정을 따르게 한다.
     *
     * @param agent 그 범주를 쓸 수 있는지 볼 에이전트. 스킬은 맡을 에이전트, 계획은 계획을 만든 비서다
     * @param madeBy 계획을 만든 실행. 스킬은 null 이고 대화의 범주를 본다
     */
    @Transactional(readOnly = true)
    public AcceptedAccount accept(CurrentUser user, Long conversationId, Agent agent, Long madeBy) {
        Conversation conversation = conversations.findById(conversationId).orElse(null);
        return new AcceptedAccount(runningCategory(user, settings.read(user.groupId()), conversation, agent, madeBy));
    }


    /**
     * 비서가 준 단계 이름을 그 일을 맡을 에이전트가 돌 범주에서 찾는다.
     *
     * @param parentExecutionId 범주를 정하는 부모 실행. 사람이 {@code /} 스킬로 맡긴 일처럼 없으면 null 이고 대화의 범주를 본다
     * @param name 비서가 준 글. 없거나 비었으면 고르지 않은 것이다
     */
    @Transactional(readOnly = true)
    public PickedTier pick(CurrentUser user, Long conversationId, Long parentExecutionId, Agent agent, String name) {
        if (name == null || name.isBlank()) {
            return PickedTier.NONE;
        }
        ModelTier tier = tierOf(name.strip());
        if (tier != null && pins.find(conversationId).isPresent()) {
            return PickedTier.of(tier);
        }
        ModelSetting setting = settings.read(user.groupId());
        Conversation conversation = conversations.findById(conversationId).orElse(null);
        OfferedTiers offered = offered(setting, runningCategory(user, setting, conversation, agent, parentExecutionId), null);
        if (tier != null && offered.offers(tier)) {
            return PickedTier.of(tier);
        }
        return PickedTier.rejected(offered.isEmpty()
            ? "지금 고를 수 있는 모델 단계가 없다. model_tier 를 비우고 다시 부른다"
            : "model_tier 의 단계가 없거나 비어 있다. 고를 수 있는 단계는 " + offered.describe() + " 다. 그 가운데서 고르거나 칸을 비우고 다시 부른다");
    }


    /**
     * 고른 단계로 돌 값이다. 맡긴 뒤에 그 단계가 비었으면 다른 단계로 바꾸지 않고 {@code MODEL_NOT_CONFIGURED} 로 거절한다.
     *
     * @param parentExecutionId {@link #pick} 과 같다
     */
    @Transactional(readOnly = true)
    public ResolvedModelTier resolve(CurrentUser user, Conversation conversation, Agent agent, Long parentExecutionId, ModelTier tier) {
        if (pins.find(conversation.id()).isPresent()) {
            return modelTiers.resolveShared(user, conversation, agent, tier);
        }
        ModelSetting setting = settings.read(user.groupId());
        String category = runningCategory(user, setting, conversation, agent, parentExecutionId);
        requireFilled(setting, category, tier);
        return category == null
            ? modelTiers.resolveShared(user, conversation, agent, tier)
            : modelTiers.resolveDelegated(user, conversation, agent, new CategoryChoice(category, tier));
    }


    /**
     * 그 실행이 돈 범주다. null 이면 공용 범주다.
     *
     * <p>개인 구독 범주로 돈 실행에는 늘 단계가 있다. 단계가 없으면 공용 단계표가 비어 profile 의 기본 모델로 돈 것이므로 provider 가 개인 구독이어도 공용 범주다.
     */
    public String categoryOf(AgentExecution execution) {
        return execution == null || execution.modelTier() == null ? null : availability.categoryOfProvider(execution.provider()).orElse(null);
    }


    /** 실행 줄에 남은 단계 이름이다. 지난 단계 이름이거나 없으면 null 이다. */
    public static ModelTier tierOf(String stored) {
        return Arrays.stream(ModelTier.values()).filter(it -> it.name().equals(stored)).findFirst().orElse(null);
    }


    /** 맡은 에이전트가 돌 범주다. 부모의 범주이고 그 에이전트가 쓸 수 없으면 공용이다. */
    private String runningCategory(CurrentUser user, ModelSetting setting, Conversation conversation, Agent agent, Long parentExecutionId) {
        String category = parentExecutionId != null ? categoryOf(executions.findById(parentExecutionId).orElse(null))
            : conversation == null ? null : modelTiers.selectedChoice(user, conversation).category();
        return category != null && availability.judge(user, agent, setting, category) == CategoryUse.USABLE ? category : null;
    }


    private static List<ModelSetting.Stop> tiersOf(ModelSetting setting, String category) {
        return category == null ? setting.tiers() : setting.personal().get(category).tiers();
    }


    private OfferedTiers offered(ModelSetting setting, String category, ModelTier selected) {
        List<ModelSetting.Stop> tiers = tiersOf(setting, category);
        ModelProviderDeclaration declaration = category == null ? null : availability.declaration(category).orElse(null);
        List<OfferedTiers.Offer> offers = tiers.stream()
            .filter(stop -> !stop.isEmpty() && !hidden(setting, stop))
            .map(stop -> new OfferedTiers.Offer(stop.tier(), declaration == null ? stop.model() : declaration.modelLabel(stop.model())))
            .toList();
        ModelTier own = selected != null && !tiers.get(selected.ordinal()).isEmpty()
            ? selected : ModelCategoryChoices.defaultTierOf(tiers, setting.defaultTier());
        return new OfferedTiers(own, offers);
    }


    /** 그룹이 숨긴 모델을 가리키는 공용 단계다. 골라도 실행이 거절되므로 고를 수 있는 단계로 보이지 않는다. 개인 구독 범주의 칸은 provider 가 비어 있다. */
    private static boolean hidden(ModelSetting setting, ModelSetting.Stop stop) {
        return stop.provider() != null && stop.model() != null && setting.hidden().hides(stop.provider(), stop.model());
    }
}
