package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ModelSelectionMode;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.modelchoice.application.DelegatedModelTiers;
import com.bifos.assistant.chat.modelchoice.application.EvaluationModelPins;
import com.bifos.assistant.chat.modelchoice.application.GroupModelCatalogService;
import com.bifos.assistant.chat.modelchoice.application.ModelCategoryAvailability;
import com.bifos.assistant.chat.modelchoice.application.ModelCategoryChoices;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.ModelVisibilityService;
import com.bifos.assistant.chat.modelchoice.application.SharedModelPolicy;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryUse;
import com.bifos.assistant.chat.modelchoice.application.dto.HiddenModels;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.chat.modelchoice.application.dto.OfferedTiers;
import com.bifos.assistant.chat.modelchoice.application.dto.PickedTier;
import com.bifos.assistant.chat.modelchoice.application.ModelOptionsService;
import com.bifos.assistant.hermes.application.dto.HermesModelCatalog;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelOptions;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.hermes.infra.client.ProfileModelDefaultsClient;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 비서가 맡기며 고른 단계를 부모 실행의 범주에서 찾고, 빈 단계와 없는 이름을 고를 수 있는 단계와 함께 거절하는지 본다. */
class DelegatedModelTiersTest {

    private static final CurrentUser USER = new CurrentUser(1L, "member@example.com", "구성원", 10L, UserRole.MEMBER);
    private static final String PERSONAL = "personal-sub";
    private static final String PERSONAL_PROVIDER = "personal-provider";
    private static final Long CONVERSATION = 77L;
    private static final Long SHARED_PARENT = 5L;
    private static final Long PERSONAL_PARENT = 6L;

    private final FakeModelSettingStore store = new FakeModelSettingStore();
    private final ModelCategoryAvailability availability = mock(ModelCategoryAvailability.class);
    private final EvaluationModelPins pins = mock(EvaluationModelPins.class);
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final Conversation conversation = mock(Conversation.class);
    private final Agent agent = mock(Agent.class);
    private DelegatedModelTiers tiers;


    @BeforeEach
    void setUp() {
        ModelVisibilityService visibility = mock(ModelVisibilityService.class);
        when(visibility.hiddenFor(any())).thenReturn(HiddenModels.none());
        ModelOptionsService options = mock(ModelOptionsService.class);
        when(options.optionsForAgent(any(), any())).thenReturn(new ModelOptions("shared-provider", "shared-fast",
            List.of(new HermesModelCatalog.Provider("shared-provider", "공용", List.of("shared-fast", "shared-deep"), Map.of())), List.of()));
        AppUserRepository users = mock(AppUserRepository.class);
        when(users.findById(1L)).thenReturn(Optional.empty());
        ModelTierService modelTiers = new ModelTierService(store, users, options, visibility, mock(GroupModelCatalogService.class), availability,
            new ModelCategoryChoices(availability), Clock.systemUTC(),
            new SharedModelPolicy(visibility, options, availability, mock(ProfileModelDefaultsClient.class)), pins);
        ConversationRepository conversations = mock(ConversationRepository.class);
        when(conversations.findById(CONVERSATION)).thenReturn(Optional.of(conversation));
        when(conversation.id()).thenReturn(CONVERSATION);
        when(conversation.modelSelectionMode()).thenReturn(ModelSelectionMode.TIER);
        when(conversation.modelTier()).thenReturn(ModelTier.HIGH);
        when(availability.declaration(PERSONAL)).thenReturn(Optional.of(new ModelProviderDeclaration(
            PERSONAL, "구독", "구독 이름", PERSONAL_PROVIDER, List.of(), List.of(), true)));
        when(availability.judge(any(), any(), any(), eq(PERSONAL))).thenReturn(CategoryUse.USABLE);
        when(availability.categoryOfProvider("shared-provider")).thenReturn(Optional.empty());
        when(availability.categoryOfProvider(PERSONAL_PROVIDER)).thenReturn(Optional.of(PERSONAL));
        parent(SHARED_PARENT, "shared-provider");
        parent(PERSONAL_PARENT, PERSONAL_PROVIDER);
        store.setting(new ModelSetting(
            stops(stop(ModelTier.INSTANT, "shared-provider", "shared-fast"), stop(ModelTier.HIGH, "shared-provider", "shared-deep")),
            ModelTier.HIGH, HiddenModels.none(), null,
            Map.of(PERSONAL, new ModelSetting.PersonalCategory(true,
                stops(stop(ModelTier.MEDIUM, null, "personal-mid"), stop(ModelTier.PRO, null, "personal-top"))))));
        tiers = new DelegatedModelTiers(store, modelTiers, availability, pins, executions, conversations);
    }


    @Test
    @DisplayName("단계를 비우면 고르지 않은 것으로 보고 부모를 따르게 한다")
    void blankIsNotPicked() {
        assertThat(pick(SHARED_PARENT, null)).isEqualTo(PickedTier.NONE);
        assertThat(pick(SHARED_PARENT, "  ")).isEqualTo(PickedTier.NONE);
    }


    @Test
    @DisplayName("낮은 단계도 높은 단계도 부모의 공용 단계표에서 찾은 모델로 돈다")
    void resolvesLowerAndHigherTierInSharedCategory() {
        assertThat(pick(SHARED_PARENT, "INSTANT")).isEqualTo(PickedTier.of(ModelTier.INSTANT));
        assertThat(pick(SHARED_PARENT, " HIGH ")).isEqualTo(PickedTier.of(ModelTier.HIGH));

        assertThat(resolve(SHARED_PARENT, ModelTier.INSTANT)).isEqualTo(ModelChoice.of("shared-provider", "shared-fast", "high"));
        assertThat(resolve(SHARED_PARENT, ModelTier.HIGH)).isEqualTo(ModelChoice.of("shared-provider", "shared-deep", "high"));
    }


    @Test
    @DisplayName("부모의 범주에서 빈 단계와 없는 이름은 고를 수 있는 단계와 모델 이름을 담아 거절하고 provider 는 알리지 않는다")
    void rejectsEmptyTierAndUnknownName() {
        for (String name : List.of("PRO", "SUPER", "instant")) {
            PickedTier picked = pick(SHARED_PARENT, name);

            assertThat(picked.accepted()).as(name).isFalse();
            assertThat(picked.problem()).as(name).contains("INSTANT(shared-fast), HIGH(shared-deep)").doesNotContain("shared-provider", "personal");
        }
    }


    @Test
    @DisplayName("채워진 단계가 하나도 없으면 비우고 다시 부르라고 거절하고 지시문에 넣을 단계도 없다")
    void rejectsWhenNothingIsFilled() {
        store.setting(ModelSetting.empty());

        assertThat(pick(SHARED_PARENT, "HIGH").problem()).contains("고를 수 있는 모델 단계가 없다", "model_tier 를 비우고");
        assertThat(tiers.offeredIn(USER, conversation, agent, true, null).isEmpty()).isTrue();
    }


    @Test
    @DisplayName("개인 구독 범주로 돈 부모가 맡기면 그 범주의 단계만 고를 수 있고 그 범주의 모델로 돈다")
    void picksInsidePersonalCategoryOfParent() {
        assertThat(pick(PERSONAL_PARENT, "PRO")).isEqualTo(PickedTier.of(ModelTier.PRO));
        assertThat(resolve(PERSONAL_PARENT, ModelTier.PRO)).isEqualTo(ModelChoice.of(PERSONAL_PROVIDER, "personal-top", "high"));
        assertThat(pick(PERSONAL_PARENT, "HIGH").problem()).contains("MEDIUM(", "PRO(").doesNotContain("INSTANT", "shared", PERSONAL_PROVIDER);
    }


    @Test
    @DisplayName("맡은 에이전트가 부모의 개인 구독 범주를 쓸 수 없으면 공용 범주의 단계에서 고르고 그 모델로 돈다")
    void fallsBackToSharedWhenAgentCannotUsePersonal() {
        when(availability.judge(any(), any(), any(), eq(PERSONAL))).thenReturn(CategoryUse.NOT_OFFERED);

        assertThat(pick(PERSONAL_PARENT, "PRO").problem()).contains("HIGH(shared-deep)");
        assertThat(pick(PERSONAL_PARENT, "HIGH")).isEqualTo(PickedTier.of(ModelTier.HIGH));
        assertThat(resolve(PERSONAL_PARENT, ModelTier.HIGH).model()).isEqualTo("shared-deep");
    }


    @Test
    @DisplayName("맡긴 뒤에 고른 단계가 비면 다른 단계로 바꾸지 않고 실패한다")
    void failsWhenPickedTierIsEmptiedLater() {
        assertThatThrownBy(() -> resolve(SHARED_PARENT, ModelTier.PRO)).isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("평가가 모델을 고정한 대화는 단계를 골라도 고정한 모델로 돌고 지시문에 단계를 알리지 않는다")
    void pinnedModelComesFirst() {
        ModelChoice pinned = ModelChoice.of("openrouter", "vendor/model:free", null);
        when(pins.find(CONVERSATION)).thenReturn(Optional.of(pinned));

        assertThat(pick(SHARED_PARENT, "PRO")).isEqualTo(PickedTier.of(ModelTier.PRO));
        assertThat(resolve(SHARED_PARENT, ModelTier.PRO)).isEqualTo(pinned);
        assertThat(tiers.offeredIn(USER, conversation, agent, true, null).isEmpty()).isTrue();
        assertThat(pick(SHARED_PARENT, "SUPER").accepted()).isFalse();
    }


    @Test
    @DisplayName("지시문에는 이 turn 이 도는 범주의 채워진 단계와 지금 단계를 알리고, 예약 작업은 정해 둔 단계를 지금 단계로 알린다")
    void offersTiersOfRunningCategory() {
        OfferedTiers human = tiers.offeredIn(USER, conversation, agent, true, null);
        OfferedTiers scheduled = tiers.offeredIn(USER, conversation, agent, false, ModelTier.INSTANT);

        assertThat(human.own()).isEqualTo(ModelTier.HIGH);
        assertThat(human.describe()).isEqualTo("INSTANT(shared-fast), HIGH(shared-deep)");
        assertThat(scheduled.own()).isEqualTo(ModelTier.INSTANT);
        assertThat(scheduled.tiers()).isEqualTo(human.tiers());

        when(conversation.modelCategory()).thenReturn(PERSONAL);
        when(conversation.modelTier()).thenReturn(ModelTier.PRO);
        OfferedTiers personal = tiers.offeredIn(USER, conversation, agent, true, null);
        assertThat(personal.own()).isEqualTo(ModelTier.PRO);
        assertThat(personal.tiers()).extracting(OfferedTiers.Offer::tier).containsExactly(ModelTier.MEDIUM, ModelTier.PRO);
    }


    private PickedTier pick(Long parent, String name) {
        return tiers.pick(USER, CONVERSATION, parent, agent, name);
    }


    private ModelChoice resolve(Long parent, ModelTier tier) {
        return tiers.resolve(USER, conversation, agent, parent, tier).choice();
    }


    private void parent(Long id, String provider) {
        AgentExecution parent = mock(AgentExecution.class);
        when(parent.provider()).thenReturn(provider);
        when(parent.modelTier()).thenReturn("HIGH");
        when(executions.findById(id)).thenReturn(Optional.of(parent));
    }


    private static ModelSetting.Stop stop(ModelTier tier, String provider, String model) {
        return new ModelSetting.Stop(tier, provider, model, "high");
    }


    /** 준 칸만 채우고 나머지는 비운 다섯 칸이다. */
    private static List<ModelSetting.Stop> stops(ModelSetting.Stop... filled) {
        return Arrays.stream(ModelTier.values())
            .map(tier -> Arrays.stream(filled).filter(it -> it.tier() == tier).findFirst().orElse(ModelSetting.Stop.empty(tier)))
            .toList();
    }
}
