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
import com.bifos.assistant.chat.modelchoice.application.dto.FollowedAccount;
import com.bifos.assistant.chat.modelchoice.application.service.FollowedModelTiers;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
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

/** 이어 하기가 원래 실행의 계정에서 값을 찾고, 그 구독을 더 쓸 수 없으면 공용으로 바꾸지 않고 거절하는지 본다. */
class FollowedModelTiersTest {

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
    private FollowedModelTiers tiers;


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
        execution(SHARED_PARENT, QuotaScope.SHARED, "shared-provider", "HIGH");
        execution(PERSONAL_PARENT, QuotaScope.PERSONAL, PERSONAL_PROVIDER, "PRO");
        store.setting(new ModelSetting(
            stops(stop(ModelTier.INSTANT, "shared-provider", "shared-fast"), stop(ModelTier.HIGH, "shared-provider", "shared-deep")),
            ModelTier.HIGH, HiddenModels.none(), null,
            Map.of(PERSONAL, new ModelSetting.PersonalCategory(true,
                stops(stop(ModelTier.MEDIUM, null, "personal-mid"), stop(ModelTier.PRO, null, "personal-top"))))));
        tiers = new FollowedModelTiers(modelTiers, new DelegatedModelTiers(store, modelTiers, availability, pins, executions, conversations),
            availability, pins, executions);
        when(availability.readable()).thenReturn(true);
    }


    @Test
    @DisplayName("공용으로 돈 실행은 선언을 읽지 못해도 공용으로, 자기 구독으로 돈 실행은 그 범주로 잇는다")
    void followsAccountOfRun() {
        assertThat(resolve(PERSONAL_PARENT, ModelTier.PRO)).isEqualTo(ModelChoice.of(PERSONAL_PROVIDER, "personal-top", "high"));

        when(availability.readable()).thenReturn(false);
        assertThat(resolve(SHARED_PARENT, ModelTier.HIGH)).isEqualTo(ModelChoice.of("shared-provider", "shared-deep", "high"));
    }


    @Test
    @DisplayName("거절된 토큰은 그 구독으로 보내 보고, 토큰이 없거나 내놓지 않는 구독과 읽지 못한 선언은 공용으로 바꾸지 않고 거절한다")
    void neverFallsBackToShared() {
        judge(CategoryUse.NOT_AUTHENTICATED);
        assertThat(resolve(PERSONAL_PARENT, ModelTier.PRO).provider()).isEqualTo(PERSONAL_PROVIDER);
        for (CategoryUse use : List.of(CategoryUse.NO_CREDENTIAL, CategoryUse.NOT_OFFERED)) {
            judge(use);
            assertRefused(ErrorCode.MODEL_CATEGORY_UNAVAILABLE);
        }
        judge(CategoryUse.UNREADABLE);
        assertRefused(ErrorCode.MODEL_PROVIDER_UNREADABLE);
    }


    @Test
    @DisplayName("구독으로 돈 실행의 범주를 찾지 못하면 선언이 없어졌는지 읽지 못했는지에 맞는 오류로 거절한다")
    void refusesWhenCategoryIsNotFound() {
        when(availability.categoryOfProvider(PERSONAL_PROVIDER)).thenReturn(Optional.empty());
        assertRefused(ErrorCode.MODEL_CATEGORY_UNAVAILABLE);

        when(availability.readable()).thenReturn(false);
        assertRefused(ErrorCode.MODEL_PROVIDER_UNREADABLE);
    }


    @Test
    @DisplayName("한도 구분이 없는 옛 실행은 provider 로 계정을 찾고, 모델을 정하지 못한 실행과 모르는 실행은 비워 지금 규칙으로 돌게 한다")
    void readsOldRunsByProvider() {
        execution(31L, null, PERSONAL_PROVIDER, "PRO");
        execution(32L, null, "shared-provider", "HIGH");
        execution(33L, null, null, null);

        assertThat(resolve(31L, ModelTier.PRO).provider()).isEqualTo(PERSONAL_PROVIDER);
        assertThat(resolve(32L, ModelTier.HIGH).provider()).isEqualTo("shared-provider");
        assertThat(tiers.resolve(USER, conversation, agent, 33L, ModelTier.HIGH)).isEmpty();
        assertThat(tiers.resolve(USER, conversation, agent, null, ModelTier.HIGH)).isEmpty();
        assertThat(tiers.accountOf(31L)).isEqualTo(tiers.accountOf(PERSONAL_PARENT));
        assertThat(tiers.accountOf(32L)).isEqualTo(tiers.accountOf(SHARED_PARENT));
        assertThat(tiers.accountOf(33L)).isEqualTo(FollowedAccount.UNKNOWN);
    }


    @Test
    @DisplayName("평가 실행은 고정한 모델이 먼저이고, 고정이 풀렸으면 provider 로 찾은 범주로 돌며 사람의 실행과 한 묶음이 되지 않는다")
    void evaluationFollowsPinThenProvider() {
        execution(41L, QuotaScope.EVALUATION, PERSONAL_PROVIDER, "PRO");
        assertThat(resolve(41L, ModelTier.PRO).provider()).isEqualTo(PERSONAL_PROVIDER);
        assertThat(tiers.accountOf(41L)).isNotEqualTo(tiers.accountOf(PERSONAL_PARENT));

        ModelChoice pinned = ModelChoice.of("openrouter", "vendor/model:free", null);
        when(pins.find(CONVERSATION)).thenReturn(Optional.of(pinned));
        assertThat(resolve(41L, ModelTier.PRO)).isEqualTo(pinned);
    }


    @Test
    @DisplayName("맡기며 고른 단계가 원래 계정에서 비었으면 다른 단계로 바꾸지 않고 거절한다")
    void refusesEmptyPickedTier() {
        assertThat(tiers.resolvePicked(USER, conversation, agent, PERSONAL_PARENT, ModelTier.PRO).orElseThrow().choice().model())
            .isEqualTo("personal-top");
        assertThatThrownBy(() -> tiers.resolvePicked(USER, conversation, agent, PERSONAL_PARENT, ModelTier.HIGH))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MODEL_NOT_CONFIGURED));
    }


    private void judge(CategoryUse use) {
        when(availability.judge(any(), any(), any(), eq(PERSONAL))).thenReturn(use);
    }


    private void assertRefused(ErrorCode code) {
        assertThatThrownBy(() -> resolve(PERSONAL_PARENT, ModelTier.PRO))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(code));
    }


    private ModelChoice resolve(Long executionId, ModelTier tier) {
        return tiers.resolve(USER, conversation, agent, executionId, tier).orElseThrow().choice();
    }


    private void execution(Long id, QuotaScope scope, String provider, String tier) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.quotaScope()).thenReturn(scope);
        when(execution.provider()).thenReturn(provider);
        when(execution.modelTier()).thenReturn(tier);
        when(executions.findById(id)).thenReturn(Optional.of(execution));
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
