package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.modelchoice.application.SharedModelPolicy;
import com.bifos.assistant.agent.domain.Agent;
import org.springframework.beans.factory.ObjectProvider;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.chat.modelchoice.application.port.PersonalCredentials;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ModelSelectionMode;
import com.bifos.assistant.chat.modelchoice.application.EvaluationModelPins;
import com.bifos.assistant.chat.modelchoice.application.GroupModelCatalogService;
import com.bifos.assistant.chat.modelchoice.application.ModelCategoryAvailability;
import com.bifos.assistant.chat.modelchoice.application.ModelCategoryChoices;
import com.bifos.assistant.chat.modelchoice.application.ModelOptionsService;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.ModelVisibilityService;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryChoice;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryUse;
import com.bifos.assistant.chat.modelchoice.application.dto.HiddenModels;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelCategoryKind;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelOptions;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelTierOptions;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.hermes.infra.client.ProfileModelDefaultsClient;
import com.bifos.assistant.hermes.application.dto.HermesModelCatalog;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 범주와 단계의 실행 해석, 범주 목록, 범주 고르기의 저장 규칙을 확인한다(Claude 구독 스펙 REQ5, REQ14, REQ17, REQ18). */
class ModelCategoryResolutionTest {

    private static final CurrentUser USER = new CurrentUser(1L, "member@example.com", "사용자", 10L, UserRole.MEMBER);

    private static final String PERSONAL = "personal-sub";

    private static final String PERSONAL_PROVIDER = "personal-provider";

    private static final ModelOptions SHARED_OPTIONS = new ModelOptions(
        "shared-provider",
        "shared-fast",
        List.of(new HermesModelCatalog.Provider("shared-provider", "공용", List.of("shared-fast", "shared-deep"), Map.of())),
        List.of());

    private final FakeModelSettingStore store = new FakeModelSettingStore();

    private final AppUserRepository users = mock(AppUserRepository.class);

    private final ModelOptionsService options = mock(ModelOptionsService.class);

    private final ModelCategoryAvailability availability = mock(ModelCategoryAvailability.class);

    private final ModelCategoryChoices choices = new ModelCategoryChoices(availability);

    private final Agent agent = mock(Agent.class);

    private final EvaluationModelPins pins = new EvaluationModelPins();

    private ModelTierService service;


    @BeforeEach
    void setUp() {
        ModelVisibilityService visibility = mock(ModelVisibilityService.class);
        when(visibility.hiddenFor(any())).thenReturn(HiddenModels.none());
        service = new ModelTierService(
            store, users, options, visibility, mock(GroupModelCatalogService.class), availability, choices, Clock.systemUTC(), new SharedModelPolicy(visibility, options, availability, mock(ProfileModelDefaultsClient.class)), pins);
        when(options.optionsForAgent(any(), any())).thenReturn(SHARED_OPTIONS);
        when(availability.declaration(PERSONAL)).thenReturn(Optional.of(declaration()));
        when(users.findById(1L)).thenReturn(Optional.empty());
        store.setting(setting(
            stops(stop(ModelTier.INSTANT, "shared-provider", "shared-fast"), stop(ModelTier.HIGH, "shared-provider", "shared-deep")),
            stops(stop(ModelTier.MEDIUM, null, "personal-mid"), stop(ModelTier.PRO, null, "personal-top")),
            ModelTier.MEDIUM));
    }


    @Test
    @DisplayName("개인 구독 범주를 고른 대화는 선언의 provider 와 그 범주 단계의 모델로 돈다")
    void personalCategoryUsesDeclaredProvider() {
        use(CategoryUse.USABLE);

        ResolvedModelTier resolved = service.resolve(USER, chosen(PERSONAL, ModelTier.PRO), agent);

        assertThat(resolved.choice()).isEqualTo(ModelChoice.of(PERSONAL_PROVIDER, "personal-top", "high"));
        assertThat(resolved.tier()).isEqualTo(ModelTier.PRO);
        assertThat(resolved.category()).isEqualTo(PERSONAL);
    }


    @Test
    @DisplayName("개인 구독 범주에서 비운 단계를 고른 대화는 그 범주의 기본 단계로 돈다")
    void emptyPersonalTierFallsBackToCategoryDefault() {
        use(CategoryUse.USABLE);

        ResolvedModelTier resolved = service.resolve(USER, chosen(PERSONAL, ModelTier.HIGH), agent);

        assertThat(resolved.choice().model()).isEqualTo("personal-mid");
        assertThat(resolved.tier()).isEqualTo(ModelTier.MEDIUM);
    }


    @Test
    @DisplayName("평가가 모델을 고정한 대화는 사용자 turn, 자동 turn, 맡긴 실행이 모두 단계와 범주 대신 그 모델로 돈다")
    void pinnedConversationRunsThePinnedModel() {
        use(CategoryUse.USABLE);
        Conversation conversation = chosen(PERSONAL, ModelTier.PRO);
        when(conversation.id()).thenReturn(77L);
        ModelChoice pinned = ModelChoice.of("openrouter", "vendor/model:free", null);
        pins.pin(77L, pinned);

        assertThat(service.resolve(USER, conversation, agent)).isEqualTo(new ResolvedModelTier(pinned, null));
        assertThat(service.resolveAutomatic(USER, conversation, agent, ModelTier.HIGH)).isEqualTo(new ResolvedModelTier(pinned, null));
        assertThat(service.resolveDelegated(USER, conversation, agent, new CategoryChoice(PERSONAL, ModelTier.PRO)))
            .isEqualTo(new ResolvedModelTier(pinned, null));

        pins.release(77L);
        assertThat(service.resolve(USER, conversation, agent).category()).isEqualTo(PERSONAL);
    }


    @Test
    @DisplayName("공용 범주에서 비운 단계를 고른 대화는 채운 첫 단계로 돌고 그 단계를 기록한다")
    void emptySharedTierRunsOnFirstFilledTier() {
        ResolvedModelTier resolved = service.resolve(USER, chosen(null, ModelTier.PRO), agent);

        assertThat(resolved.choice()).isEqualTo(ModelChoice.of("shared-provider", "shared-fast", "high"));
        assertThat(resolved.tier()).isNotEqualTo(ModelTier.PRO);
        assertThat(resolved.category()).isNull();
    }


    @Test
    @DisplayName("대화가 고른 범주의 토큰이 없으면 MODEL_CATEGORY_UNAVAILABLE 로 거절한다")
    void chosenCategoryWithoutCredentialFails() {
        use(CategoryUse.NO_CREDENTIAL);

        assertThatThrownBy(() -> service.resolve(USER, chosen(PERSONAL, ModelTier.MEDIUM), agent))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MODEL_CATEGORY_UNAVAILABLE));
    }


    @Test
    @DisplayName("대화가 고른 범주의 선언을 한 번도 읽지 못했으면 공용으로 돌리지 않고 거절한다")
    void unreadableDeclarationsFail() {
        use(CategoryUse.UNREADABLE);

        assertThatThrownBy(() -> service.resolve(USER, chosen(PERSONAL, ModelTier.MEDIUM), agent))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MODEL_PROVIDER_UNREADABLE));
    }


    @Test
    @DisplayName("관리자가 끈 범주를 고른 대화는 같은 단계의 공용 모델로 돈다")
    void offeredNoLongerRunsShared() {
        use(CategoryUse.NOT_OFFERED);

        ResolvedModelTier resolved = service.resolve(USER, chosen(PERSONAL, ModelTier.HIGH), agent);

        assertThat(resolved.choice()).isEqualTo(ModelChoice.of("shared-provider", "shared-deep", "high"));
        assertThat(resolved.category()).isNull();
    }


    @Test
    @DisplayName("대화가 고른 범주는 profile 목록에 아직 인증됨이 아니어도 그대로 보낸다")
    void chosenButNotAuthenticatedStillSends() {
        use(CategoryUse.NOT_AUTHENTICATED);

        assertThat(service.resolve(USER, chosen(PERSONAL, ModelTier.MEDIUM), agent).category()).isEqualTo(PERSONAL);
    }


    @Test
    @DisplayName("사용자 기본에서 온 범주를 쓸 수 없으면 실패하지 않고 공용 범주로 시작한다")
    void userDefaultCategoryFallsBackToShared() {
        userDefault(PERSONAL, ModelTier.INSTANT);
        use(CategoryUse.NO_CREDENTIAL);

        ResolvedModelTier resolved = service.resolve(USER, mock(Conversation.class), agent);

        assertThat(resolved.choice()).isEqualTo(ModelChoice.of("shared-provider", "shared-fast", "high"));
    }


    @Test
    @DisplayName("원래 실행의 개인 구독 범주에서 판단 단계의 모델을 고른다")
    void judgeUsesOriginCategory() {
        when(availability.categoryOfProvider(PERSONAL_PROVIDER)).thenReturn(Optional.of(PERSONAL));
        use(CategoryUse.USABLE);

        ResolvedModelTier resolved = service.judgeChoice(USER, agent, PERSONAL_PROVIDER, ModelTier.MEDIUM);

        assertThat(resolved.category()).isEqualTo(PERSONAL);
        assertThat(resolved.choice()).isEqualTo(ModelChoice.of(PERSONAL_PROVIDER, "personal-mid", "high"));
    }


    @Test
    @DisplayName("개인 구독 범주의 판단 칸이 비었거나 범주를 쓸 수 없으면 공용 판단 모델을 고른다")
    void judgeFallsBackToShared() {
        when(availability.categoryOfProvider(PERSONAL_PROVIDER)).thenReturn(Optional.of(PERSONAL));
        use(CategoryUse.USABLE);
        assertThat(service.judgeChoice(USER, agent, PERSONAL_PROVIDER, ModelTier.INSTANT).choice())
            .isEqualTo(ModelChoice.of("shared-provider", "shared-fast", "high"));
        store.setting(setting(stops(stop(ModelTier.INSTANT, "shared-provider", "shared-fast")),
            stops(stop(ModelTier.INSTANT, null, "personal-fast")), ModelTier.INSTANT));
        use(CategoryUse.NO_CREDENTIAL);
        ResolvedModelTier fallback = service.judgeChoice(USER, agent, PERSONAL_PROVIDER, ModelTier.INSTANT);
        assertThat(fallback.choice()).isEqualTo(ModelChoice.of("shared-provider", "shared-fast", "high"));
        assertThat(fallback.category()).isNull();
    }


    @Test
    @DisplayName("사용자 기본 범주가 없으면 대화가 개인 구독 범주를 골랐어도 자동 turn 은 공용 범주로 돈다")
    void automaticTurnsUseShared() {
        use(CategoryUse.USABLE);
        Conversation conversation = chosen(PERSONAL, ModelTier.INSTANT);

        assertThat(service.resolveAutomatic(USER, conversation, agent, null).choice().provider()).isEqualTo("shared-provider");
        assertThat(service.resolveAutomatic(USER, conversation, agent, ModelTier.HIGH).choice().model()).isEqualTo("shared-deep");
    }


    @Test
    @DisplayName("맡긴 실행은 부모의 범주를 따르고 맡은 에이전트에서 쓸 수 없으면 공용 범주로 돈다")
    void delegatedRunsFollowParentOrFallBack() {
        Agent other = mock(Agent.class);
        when(availability.judge(any(), eq(agent), any(), eq(PERSONAL))).thenReturn(CategoryUse.USABLE);
        when(availability.judge(any(), eq(other), any(), eq(PERSONAL))).thenReturn(CategoryUse.NOT_OFFERED);
        Conversation conversation = chosen(null, ModelTier.INSTANT);
        CategoryChoice parent = new CategoryChoice(PERSONAL, ModelTier.PRO);

        assertThat(service.resolveDelegated(USER, conversation, agent, parent).choice().provider()).isEqualTo(PERSONAL_PROVIDER);
        assertThat(service.resolveDelegated(USER, conversation, other, parent).choice())
            .isEqualTo(ModelChoice.of("shared-provider", "shared-fast", "high"));
    }


    @Test
    @DisplayName("공용 단계표가 비면 공용 범주로 맡긴 실행은 부모처럼 단계 없이 맡은 에이전트 profile 의 기본 모델로 돈다")
    void sharedDelegationUsesProfileDefaultWhenTiersAreEmpty() {
        use(CategoryUse.USABLE);
        store.setting(setting(stops(), stops(stop(ModelTier.INSTANT, null, "personal-fast"), stop(ModelTier.MEDIUM, null, "personal-mid")), null));
        Agent sameDefault = mock(Agent.class);
        Agent otherDefault = mock(Agent.class);
        ModelChoice profileModel = ModelChoice.stored(PERSONAL_PROVIDER, "personal-mid", null);
        ModelChoice otherModel = ModelChoice.stored("shared-provider", "shared-deep", null);
        when(options.profileDefaultOf(agent)).thenReturn(profileModel);
        when(options.profileDefaultOf(sameDefault)).thenReturn(profileModel);
        when(options.profileDefaultOf(otherDefault)).thenReturn(otherModel);
        Conversation conversation = mock(Conversation.class);

        ResolvedModelTier parent = service.resolve(USER, conversation, agent);

        assertThat(parent).isEqualTo(new ResolvedModelTier(profileModel, null));
        assertThat(service.resolveShared(USER, conversation, sameDefault, null)).isEqualTo(parent);
        assertThat(service.resolveShared(USER, conversation, otherDefault, null)).isEqualTo(new ResolvedModelTier(otherModel, null));
    }


    @Test
    @DisplayName("토큰을 지운 대화의 목록에만 쓸 수 없는 범주가 고른 상태로 남는다")
    void unavailableCategoryStaysOnlyInItsConversation() {
        use(CategoryUse.NO_CREDENTIAL);

        ModelTierOptions chosenList = service.optionsFor(USER, agent, chosen(PERSONAL, ModelTier.MEDIUM));
        ModelTierOptions freshList = service.optionsFor(USER, agent, null);

        assertThat(chosenList.categories()).extracting(ModelTierOptions.Category::id, ModelTierOptions.Category::available)
            .containsExactly(tuple(null, true), tuple(PERSONAL, false));
        assertThat(chosenList.selectedCategory()).isEqualTo(PERSONAL);
        assertThat(freshList.categories()).extracting(ModelTierOptions.Category::kind).containsExactly(ModelCategoryKind.SHARED);
        assertThat(freshList.selectedCategory()).isNull();
    }


    @Test
    @DisplayName("쓸 수 있는 개인 구독 범주는 채운 단계와 기본 단계를 함께 낸다")
    void usableCategoryListsFilledTiers() {
        use(CategoryUse.USABLE);
        userDefault(PERSONAL, null);

        ModelTierOptions listed = service.optionsFor(USER, agent, null);

        ModelTierOptions.Category personal = listed.categories().get(1);
        assertThat(personal.name()).isEqualTo("구독");
        assertThat(personal.defaultTier()).isEqualTo(ModelTier.MEDIUM);
        assertThat(personal.tiers()).extracting(ModelTierOptions.Tier::tier).containsExactly(ModelTier.MEDIUM, ModelTier.PRO);
        assertThat(personal.tiers()).extracting(ModelTierOptions.Tier::provider).containsOnlyNulls();
        assertThat(listed.selectedCategory()).isEqualTo(PERSONAL);
    }


    @Test
    @DisplayName("범주를 바꾸면 채운 단계는 이어 쓰고 빈 단계는 그 범주의 기본 단계로 바꾼다")
    void switchingKeepsOrDefaultsTier() {
        use(CategoryUse.USABLE);
        ModelSetting setting = store.current();

        assertThat(choices.choose(USER, agent, setting, chosen(null, ModelTier.PRO), null, true, PERSONAL, ModelTier.PRO))
            .isEqualTo(new CategoryChoice(PERSONAL, ModelTier.PRO));
        assertThat(choices.choose(USER, agent, setting, chosen(null, ModelTier.HIGH), null, true, PERSONAL, ModelTier.HIGH))
            .isEqualTo(new CategoryChoice(PERSONAL, ModelTier.MEDIUM));
        assertThat(choices.choose(USER, agent, setting, chosen(PERSONAL, ModelTier.MEDIUM), null, true, null, ModelTier.MEDIUM))
            .isEqualTo(new CategoryChoice(null, ModelTier.INSTANT));
    }


    @Test
    @DisplayName("고른 적이 없는 대화는 쓸 수 있는 사용자 기본 범주를 지금 범주로 보고 공용으로 바꿀 때 빈 단계를 기본 단계로 바꾼다")
    void unchosenConversationSwitchesFromUserDefault() {
        use(CategoryUse.USABLE);

        assertThat(choices.choose(USER, agent, store.current(), mock(Conversation.class), PERSONAL, true, null, ModelTier.PRO))
            .isEqualTo(new CategoryChoice(null, ModelTier.INSTANT));
        assertThat(choices.choose(USER, agent, store.current(), mock(Conversation.class), PERSONAL, true, PERSONAL, ModelTier.PRO))
            .isEqualTo(new CategoryChoice(PERSONAL, ModelTier.PRO));
    }


    @Test
    @DisplayName("고른 범주가 아직 인증됨이 아니어도 그 범주 안에서 단계를 바꿀 수 있고 그 범주로 새로 바꿀 수는 없다")
    void notAuthenticatedCategoryAllowsTierChangeOnly() {
        use(CategoryUse.NOT_AUTHENTICATED);

        assertThat(choices.choose(USER, agent, store.current(), chosen(PERSONAL, ModelTier.MEDIUM), null, true, PERSONAL, ModelTier.PRO))
            .isEqualTo(new CategoryChoice(PERSONAL, ModelTier.PRO));
        assertThatThrownBy(() -> choices.choose(USER, agent, store.current(), chosen(null, ModelTier.INSTANT), null, true, PERSONAL, ModelTier.PRO))
            .isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("사용자가 보낸 turn 만 대화의 범주를 읽고 예약 작업과 살펴보기, 사람이 없는 트리의 결과 turn 은 읽지 않는다")
    void onlyUserTurnsFollowConversationCategory() {
        assertThat(TurnIntent.followsConversationModel(new TurnIntent.Fresh())).isTrue();
        assertThat(TurnIntent.followsConversationModel(new TurnIntent.DelegationResults(null, false, List.of(), false))).isTrue();
        assertThat(TurnIntent.followsConversationModel(new TurnIntent.DelegationResults(null, false, List.of(), true))).isFalse();
        assertThat(TurnIntent.followsConversationModel(new TurnIntent.Scheduled("알림", null))).isFalse();
        assertThat(TurnIntent.followsConversationModel(new TurnIntent.ProactiveCheck(null))).isFalse();
    }


    @Test
    @DisplayName("공용 단계표가 모두 비었으면 범주만 바꾸고 단계를 비운다")
    void switchingToEmptySharedClearsTier() {
        store.setting(setting(stops(), stops(stop(ModelTier.MEDIUM, null, "personal-mid")), null));
        use(CategoryUse.NO_CREDENTIAL);

        assertThat(choices.choose(USER, agent, store.current(), chosen(PERSONAL, ModelTier.MEDIUM), null, true, null, ModelTier.MEDIUM))
            .isEqualTo(new CategoryChoice(null, null));
    }


    @Test
    @DisplayName("쓸 수 없는 범주로 바꾸거나 다시 고르는 요청은 거절한다")
    void unavailableCategoryIsRejected() {
        use(CategoryUse.NO_CREDENTIAL);

        assertThatThrownBy(() -> choices.choose(USER, agent, store.current(), chosen(null, ModelTier.INSTANT), null, true, PERSONAL, ModelTier.INSTANT))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> choices.choose(USER, agent, store.current(), chosen(PERSONAL, ModelTier.MEDIUM), null, true, PERSONAL, ModelTier.PRO))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }


    @Test
    @DisplayName("범주 없는 옛 요청은 지금 범주를 그대로 두고 단계만 바꾼다")
    void legacyBodyKeepsCategory() {
        use(CategoryUse.USABLE);

        assertThat(choices.choose(USER, agent, store.current(), chosen(PERSONAL, ModelTier.MEDIUM), null, false, null, ModelTier.PRO))
            .isEqualTo(new CategoryChoice(PERSONAL, ModelTier.PRO));
        assertThatThrownBy(() -> choices.choose(USER, agent, store.current(), chosen(PERSONAL, ModelTier.MEDIUM), null, false, null, ModelTier.HIGH))
            .isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("사람 없는 실행(자동 turn, 추천 질문)은 사용자 기본 범주가 있으면 대화 선택과 상관없이 그 범주의 기본 단계로 돈다")
    void unattendedRunsUseUserDefaultCategory() {
        use(CategoryUse.USABLE);
        userDefault(PERSONAL, ModelTier.PRO);

        ResolvedModelTier automatic = service.resolveAutomatic(USER, chosen(null, ModelTier.INSTANT), agent, null);
        ResolvedModelTier detached = service.ownerDetachedChoice(USER, agent);

        assertThat(automatic.category()).isEqualTo(PERSONAL);
        assertThat(automatic.choice()).isEqualTo(ModelChoice.of(PERSONAL_PROVIDER, "personal-top", "high"));
        assertThat(detached).isEqualTo(automatic);
    }


    @Test
    @DisplayName("예약 작업에 정한 단계가 있으면 사용자 기본 범주의 그 단계로 돌고, 그 칸이 비었으면 공용 범주의 그 단계로 돈다")
    void scheduledTierAppliesInsideUserCategory() {
        use(CategoryUse.USABLE);
        userDefault(PERSONAL, ModelTier.PRO);

        assertThat(service.resolveAutomatic(USER, null, agent, ModelTier.MEDIUM).choice().model()).isEqualTo("personal-mid");
        ResolvedModelTier emptyStop = service.resolveAutomatic(USER, null, agent, ModelTier.HIGH);
        assertThat(emptyStop.category()).isNull();
        assertThat(emptyStop.choice().model()).isEqualTo("shared-deep");
    }


    @Test
    @DisplayName("사용자 기본 범주가 없으면 토큰이 있어도 사람 없는 실행은 공용 범주로 돈다")
    void unattendedRunsWithoutDefaultCategoryStayShared() {
        use(CategoryUse.USABLE);
        userDefault(null, ModelTier.HIGH);

        assertThat(service.resolveAutomatic(USER, null, agent, null).choice().model()).isEqualTo("shared-deep");
        assertThat(service.ownerDetachedChoice(USER, agent).category()).isNull();
    }


    @Test
    @DisplayName("기본 범주의 토큰이 없거나, 인증되지 않았거나, 그 에이전트에서 쓸 수 없거나, 선언을 못 읽으면 사람 없는 실행은 실패하지 않고 공용으로 돈다")
    void unattendedRunsFallBackWhenCategoryUnusable() {
        userDefault(PERSONAL, ModelTier.INSTANT);
        for (CategoryUse use : List.of(CategoryUse.NO_CREDENTIAL, CategoryUse.NOT_AUTHENTICATED, CategoryUse.NOT_OFFERED,
            CategoryUse.UNREADABLE)) {
            use(use);

            assertThat(service.resolveAutomatic(USER, null, agent, null).choice().model()).as("%s", use).isEqualTo("shared-fast");
            assertThat(service.ownerDetachedChoice(USER, agent).category()).as("%s", use).isNull();
        }
    }


    @Test
    @DisplayName("기본 범주의 토큰이 거절됐으면 사람 없는 실행은 실패를 되풀이하지 않고 공용으로 돈다")
    void rejectedTokenFallsBackToShared() {
        use(CategoryUse.USABLE);
        userDefault(PERSONAL, ModelTier.PRO);
        when(availability.rejectedOrExpired(any(), eq(PERSONAL))).thenReturn(true);

        assertThat(service.resolveAutomatic(USER, null, agent, null).category()).isNull();
        assertThat(service.ownerDetachedChoice(USER, agent).category()).isNull();
    }


    @Test
    @DisplayName("공용 범주로 돈 부모가 맡긴 실행은 사용자 기본 범주가 있어도 공용으로 남고, 채점 실행도 공용이다")
    void sharedParentAndEvaluationStayShared() {
        use(CategoryUse.USABLE);
        userDefault(PERSONAL, ModelTier.INSTANT);

        assertThat(service.resolveShared(USER, chosen(null, ModelTier.HIGH), agent, null).category()).isNull();
        assertThat(service.detachedChoice(USER, agent).category()).isNull();
    }


    @Test
    @DisplayName("다른 가족의 사람 없는 실행은 토큰을 넣은 사용자의 에이전트에서도 자기 에이전트에서도 그 토큰의 범주로 돌지 않는다")
    void otherMembersRunsNeverUseThisUsersToken() {
        CurrentUser other = new CurrentUser(2L, "other@example.com", "다른 가족", 10L, UserRole.MEMBER);
        ModelProviderDeclarations declarations = mock(ModelProviderDeclarations.class);
        when(declarations.current()).thenReturn(Optional.of(List.of(declaration())));
        when(declarations.find(PERSONAL)).thenReturn(Optional.of(declaration()));
        PersonalCredentials credentials = mock(PersonalCredentials.class);
        when(credentials.usable(USER.id(), PERSONAL)).thenReturn(true);
        @SuppressWarnings("unchecked")
        ObjectProvider<PersonalCredentials> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(credentials);
        when(options.unfilteredForAgent(any())).thenReturn(new ModelOptions("shared-provider", "shared-fast",
            List.of(new HermesModelCatalog.Provider(PERSONAL_PROVIDER, "구독", List.of("personal-mid"), Map.of())), List.of()));
        ModelVisibilityService visibility = mock(ModelVisibilityService.class);
        when(visibility.hiddenFor(any())).thenReturn(HiddenModels.none());
        ModelCategoryAvailability real = new ModelCategoryAvailability(declarations, options, provider);
        ModelTierService judged = new ModelTierService(store, users, options, visibility, mock(GroupModelCatalogService.class), real,
            new ModelCategoryChoices(real), Clock.systemUTC(), new SharedModelPolicy(visibility, options, real, mock(ProfileModelDefaultsClient.class)),
            pins);
        AppUser stored = mock(AppUser.class);
        when(stored.modelDefaultCategory()).thenReturn(PERSONAL);
        when(users.findById(any())).thenReturn(Optional.of(stored));
        Agent mine = privateAgentOf(USER);
        Agent theirs = privateAgentOf(other);

        assertThat(judged.resolveAutomatic(USER, null, mine, null).category()).isEqualTo(PERSONAL);
        assertThat(judged.resolveAutomatic(other, null, mine, null).category()).isNull();
        assertThat(judged.resolveAutomatic(other, null, theirs, null).category()).isNull();
    }


    @Test
    @DisplayName("고른 적이 없는 사용자는 새 대화, 사람 없는 실행, 부모 없는 맡김, 추천 질문이 모두 그룹 기본 범주와 단계로 돈다")
    void unchosenUserRunsOnGroupDefaultCategory() {
        use(CategoryUse.USABLE);
        groupDefault(PERSONAL, ModelTier.PRO);
        userDefault(null, null);
        Conversation fresh = mock(Conversation.class);

        ResolvedModelTier turn = service.resolve(USER, fresh, agent);

        assertThat(turn.category()).isEqualTo(PERSONAL);
        assertThat(turn.choice()).isEqualTo(ModelChoice.of(PERSONAL_PROVIDER, "personal-top", "high"));
        assertThat(service.resolveAutomatic(USER, fresh, agent, null)).isEqualTo(turn);
        assertThat(service.resolveAutomatic(USER, null, agent, ModelTier.MEDIUM).choice().model()).isEqualTo("personal-mid");
        assertThat(service.resolveDelegated(USER, fresh, agent, null)).isEqualTo(turn);
        assertThat(service.ownerDetachedChoice(USER, agent)).isEqualTo(turn);
        ModelTierOptions listed = service.optionsFor(USER, agent, null);
        assertThat(listed.selectedCategory()).isEqualTo(PERSONAL);
        assertThat(listed.userDefaultTier()).isNull();
        assertThat(listed.categories().get(1).defaultTier()).isEqualTo(ModelTier.PRO);
    }


    @Test
    @DisplayName("공용 범주를 골랐거나 다른 단계를 고른 사용자와 대화에서 고른 값은 그룹 기본 범주로 바뀌지 않는다")
    void groupDefaultNeverReplacesChosenValues() {
        use(CategoryUse.USABLE);
        groupDefault(PERSONAL, ModelTier.MEDIUM);
        userDefault(null, ModelTier.HIGH);

        assertThat(service.resolve(USER, mock(Conversation.class), agent).choice().model()).isEqualTo("shared-deep");
        assertThat(service.resolveAutomatic(USER, null, agent, null).choice().model()).isEqualTo("shared-deep");
        assertThat(service.ownerDetachedChoice(USER, agent).category()).isNull();
        assertThat(service.optionsFor(USER, agent, null).selectedCategory()).isNull();

        userDefault(PERSONAL, ModelTier.PRO);
        assertThat(service.resolveAutomatic(USER, null, agent, null).choice().model()).isEqualTo("personal-top");

        userDefault(null, null);
        assertThat(service.resolve(USER, chosen(null, ModelTier.INSTANT), agent).choice().model()).isEqualTo("shared-fast");
    }


    @Test
    @DisplayName("그룹 기본 범주를 쓸 수 없는 사용자는 실패하지 않고 공용 범주로 돌고, 거절된 토큰은 사람 없는 실행만 공용으로 돌린다")
    void unusableGroupDefaultRunsShared() {
        groupDefault(PERSONAL, ModelTier.MEDIUM);
        userDefault(null, null);
        for (CategoryUse use : List.of(CategoryUse.NO_CREDENTIAL, CategoryUse.NOT_AUTHENTICATED, CategoryUse.NOT_OFFERED,
            CategoryUse.UNREADABLE)) {
            use(use);

            assertThat(service.resolve(USER, mock(Conversation.class), agent).category()).as("%s", use).isNull();
            assertThat(service.resolveAutomatic(USER, null, agent, null).category()).as("%s", use).isNull();
            assertThat(service.optionsFor(USER, agent, null).selectedCategory()).as("%s", use).isNull();
        }
        use(CategoryUse.USABLE);
        when(availability.rejectedOrExpired(any(), eq(PERSONAL))).thenReturn(true);

        assertThat(service.resolveAutomatic(USER, null, agent, null).category()).isNull();
        assertThat(service.resolve(USER, mock(Conversation.class), agent).category()).isEqualTo(PERSONAL);
    }


    @Test
    @DisplayName("그룹 기본 범주를 끄거나 그 단계를 비우면 사람이 보낸 turn 과 사람 없는 실행이 함께 공용 범주로 돈다")
    void disabledGroupDefaultRunsShared() {
        use(CategoryUse.USABLE);
        userDefault(null, null);
        groupDefault(PERSONAL, ModelTier.HIGH);
        assertThat(service.resolve(USER, mock(Conversation.class), agent).choice().model()).isEqualTo("shared-deep");
        assertThat(service.resolveAutomatic(USER, null, agent, null).choice().model()).isEqualTo("shared-deep");

        groupDefault(PERSONAL, ModelTier.MEDIUM);
        store.setting(store.current().withPersonal(PERSONAL,
            new ModelSetting.PersonalCategory(false, store.current().personal().get(PERSONAL).tiers())));
        assertThat(service.startingChoice(USER)).isEqualTo(new CategoryChoice(null, ModelTier.MEDIUM));
    }


    @Test
    @DisplayName("품질 평가 계정은 토큰이 있어도 그룹 기본 범주를 따르지 않고 공용 범주로 돌고, 스스로 고른 범주가 있으면 채점을 그 범주로 돌린다")
    void evaluationUserIgnoresGroupDefaultCategory() {
        use(CategoryUse.USABLE);
        groupDefault(PERSONAL, ModelTier.MEDIUM);
        AppUser evaluation = mock(AppUser.class);
        when(evaluation.evaluation()).thenReturn(true);
        when(users.findById(1L)).thenReturn(Optional.of(evaluation));

        assertThat(service.resolve(USER, mock(Conversation.class), agent).category()).isNull();
        assertThat(service.resolveAutomatic(USER, null, agent, null).category()).isNull();
        assertThat(service.ownerDetachedChoice(USER, agent).category()).isNull();

        when(evaluation.modelDefaultCategory()).thenReturn(PERSONAL);
        when(evaluation.modelDefaultTier()).thenReturn(ModelTier.PRO.name());
        assertThat(service.ownerDetachedChoice(USER, agent).choice().model()).isEqualTo("personal-top");
    }


    private void groupDefault(String category, ModelTier tier) {
        store.setting(store.current().withGroupDefault(new CategoryChoice(category, tier)));
    }


    private static Agent privateAgentOf(CurrentUser owner) {
        Agent owned = mock(Agent.class);
        when(owned.visibility()).thenReturn(AgentVisibility.PRIVATE);
        when(owned.ownerUserId()).thenReturn(owner.id());
        return owned;
    }


    private void use(CategoryUse use) {
        when(availability.judge(any(), any(), any(), eq(PERSONAL))).thenReturn(use);
    }


    private void userDefault(String category, ModelTier tier) {
        AppUser stored = mock(AppUser.class);
        when(stored.modelDefaultCategory()).thenReturn(category);
        when(stored.modelDefaultTier()).thenReturn(tier == null ? null : tier.name());
        when(users.findById(1L)).thenReturn(Optional.of(stored));
    }


    private static Conversation chosen(String category, ModelTier tier) {
        Conversation conversation = mock(Conversation.class);
        when(conversation.modelSelectionMode()).thenReturn(ModelSelectionMode.TIER);
        when(conversation.modelCategory()).thenReturn(category);
        when(conversation.modelTier()).thenReturn(tier);
        return conversation;
    }


    private static ModelProviderDeclaration declaration() {
        return new ModelProviderDeclaration(
            PERSONAL, "구독", "구독 이름", PERSONAL_PROVIDER, List.of(), List.of(), true);
    }


    private static ModelSetting setting(List<ModelSetting.Stop> shared, List<ModelSetting.Stop> personal, ModelTier defaultTier) {
        return new ModelSetting(shared, defaultTier, HiddenModels.none(), null,
            Map.of(PERSONAL, new ModelSetting.PersonalCategory(true, personal)));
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
