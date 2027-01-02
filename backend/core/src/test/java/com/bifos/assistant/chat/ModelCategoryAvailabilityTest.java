package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.chat.modelchoice.application.ModelCategoryAvailability;
import com.bifos.assistant.chat.modelchoice.application.ModelOptionsService;
import com.bifos.assistant.chat.modelchoice.application.ModelVisibilityService;
import com.bifos.assistant.chat.modelchoice.application.SharedModelPolicy;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryUse;
import com.bifos.assistant.chat.modelchoice.application.dto.HiddenModels;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelOptions;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.chat.modelchoice.application.port.PersonalCredentials;
import com.bifos.assistant.hermes.infra.client.ProfileModelDefaultsClient;
import com.bifos.assistant.hermes.application.dto.ProfileModelDefaults;
import com.bifos.assistant.hermes.application.dto.HermesModelCatalog;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.hermes.application.port.HermesModelProviderClient;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** 개인 구독 범주를 쓸 수 있는 조건을 줄마다 확인한다(Claude 구독 설계 「범주를 쓸 수 있는 조건」). */
class ModelCategoryAvailabilityTest {

    private static final CurrentUser OWNER = new CurrentUser(1L, "owner@example.com", "주인", 10L, UserRole.MEMBER);

    private static final String PERSONAL = "personal-sub";

    private static final String PROVIDER = "personal-provider";

    private final HermesModelProviderClient client = mock(HermesModelProviderClient.class);

    private final ModelOptionsService options = mock(ModelOptionsService.class);

    private final PersonalCredentials credentials = mock(PersonalCredentials.class);

    @SuppressWarnings("unchecked")
    private final ObjectProvider<PersonalCredentials> credentialBeans = mock(ObjectProvider.class);

    private final ModelCategoryAvailability availability = new ModelCategoryAvailability(
        new ModelProviderDeclarations(client, Clock.systemUTC()), options, credentialBeans);


    @Test
    @DisplayName("모든 조건을 채우면 쓸 수 있다")
    void usableWhenEveryConditionHolds() {
        ready();

        assertThat(availability.judge(OWNER, agent(1L), setting(true, true), PERSONAL))
            .isEqualTo(CategoryUse.USABLE);
    }


    @Test
    @DisplayName("관리자가 켜지 않았거나 채운 단계가 없거나 설정에 그 범주가 없으면 내지 않는다")
    void adminSettingGatesCategory() {
        ready();
        Agent agent = agent(1L);

        assertThat(availability.judge(OWNER, agent, setting(false, true), PERSONAL)).isEqualTo(CategoryUse.NOT_OFFERED);
        assertThat(availability.judge(OWNER, agent, setting(true, false), PERSONAL)).isEqualTo(CategoryUse.NOT_OFFERED);
        assertThat(availability.judge(OWNER, agent, setting(true, true), "other")).isEqualTo(CategoryUse.NOT_OFFERED);
    }


    @Test
    @DisplayName("선언을 한 번도 읽지 못했으면 읽지 못함이고 지금 선언에 없으면 내지 않는다")
    void declarationsGateCategory() {
        ready();
        when(client.listProviders()).thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));
        assertThat(availability.judge(OWNER, agent(1L), setting(true, true), PERSONAL))
            .isEqualTo(CategoryUse.UNREADABLE);

        ModelCategoryAvailability withoutDeclaration = new ModelCategoryAvailability(
            new ModelProviderDeclarations(() -> List.of(), Clock.systemUTC()), options, credentialBeans);
        assertThat(withoutDeclaration.judge(OWNER, agent(1L), setting(true, true), PERSONAL))
            .isEqualTo(CategoryUse.NOT_OFFERED);
    }


    @Test
    @DisplayName("남의 에이전트에서는 내지 않는다")
    void onlyOwnersAgent() {
        ready();

        assertThat(availability.judge(OWNER, agent(2L), setting(true, true), PERSONAL))
            .isEqualTo(CategoryUse.NOT_OFFERED);
    }


    @Test
    @DisplayName("토큰 항목이 없거나 토큰 저장 장치가 아직 없으면 토큰 없음이다")
    void credentialGatesCategory() {
        ready();
        when(credentials.usable(1L, PERSONAL)).thenReturn(false);
        assertThat(availability.judge(OWNER, agent(1L), setting(true, true), PERSONAL))
            .isEqualTo(CategoryUse.NO_CREDENTIAL);

        when(credentialBeans.getIfAvailable()).thenReturn(null);
        assertThat(availability.judge(OWNER, agent(1L), setting(true, true), PERSONAL))
            .isEqualTo(CategoryUse.NO_CREDENTIAL);
    }


    @Test
    @DisplayName("profile 목록에 provider 가 없거나 목록을 읽지 못하면 아직 인증됨이 아니다")
    void profileCatalogGatesAuthentication() {
        ready();
        Agent agent = agent(1L);
        when(options.unfilteredForAgent(agent)).thenReturn(catalog("shared-provider"));
        assertThat(availability.judge(OWNER, agent, setting(true, true), PERSONAL)).isEqualTo(CategoryUse.NOT_AUTHENTICATED);

        when(options.unfilteredForAgent(agent)).thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));
        assertThat(availability.judge(OWNER, agent, setting(true, true), PERSONAL)).isEqualTo(CategoryUse.NOT_AUTHENTICATED);
    }


    @Test
    @DisplayName("Hermes provider 이름으로 선언 id 를 찾고 공용 provider 는 찾지 못한다")
    void mapsProviderToCategory() {
        ready();

        assertThat(availability.categoryOfProvider(PROVIDER)).contains(PERSONAL);
        assertThat(availability.categoryOfProvider("shared-provider")).isEmpty();
        assertThat(availability.categoryOfProvider(null)).isEmpty();
    }


    @Test
    @DisplayName("범주가 꺼져도 항목이 남은 에이전트의 공용 실행은 토큰을 읽는 provider 로 보내지 않는다")
    void rejectsSharedTokenReadersOnlyForAgentsWithStoredCredential() {
        ready();
        when(client.listProviders()).thenReturn(List.of(
            new ModelProviderDeclaration(PERSONAL, "구독", "구독 이름", PROVIDER, List.of(), List.of("anthropic"), true)));
        when(credentials.usable(1L, PERSONAL)).thenReturn(false);
        when(credentials.contains(1L, PERSONAL)).thenReturn(true);
        ModelVisibilityService visibility = mock(ModelVisibilityService.class);
        when(visibility.hidden()).thenReturn(HiddenModels.none());
        ProfileModelDefaultsClient defaults = mock(ProfileModelDefaultsClient.class);
        SharedModelPolicy shared = new SharedModelPolicy(visibility, options, availability, defaults);
        Agent privateWithToken = agent(1L);
        ModelChoice direct = ModelChoice.of("anthropic", "claude-direct", null);
        when(defaults.readCurrent(privateWithToken.hermesProfile())).thenReturn(new ProfileModelDefaults("anthropic", "claude-direct", null));
        assertThat(availability.judge(OWNER, privateWithToken, setting(false, true), PERSONAL)).isEqualTo(CategoryUse.NOT_OFFERED);

        assertThatThrownBy(() -> shared.requireRunnable(privateWithToken, direct))
            .isInstanceOf(ApiException.class)
            .satisfies(ex -> assertThat(((ApiException)ex).code()).isEqualTo(ErrorCode.MODEL_HIDDEN));
        assertThatThrownBy(() -> shared.requireRunnable(privateWithToken, ModelChoice.defaults()))
            .isInstanceOf(ApiException.class)
            .satisfies(ex -> assertThat(((ApiException)ex).code()).isEqualTo(ErrorCode.MODEL_NOT_CONFIGURED));
        shared.requireRunnable(privateWithToken, ModelChoice.of("openai-codex", "gpt", null));
        shared.requireRunnable(agent(2L), direct);
        shared.requireRunnable(agent(null), direct);
    }


    private void ready() {
        when(client.listProviders()).thenReturn(List.of(
            new ModelProviderDeclaration(PERSONAL, "구독", "구독 이름", PROVIDER, List.of(), List.of(), true)));
        when(credentialBeans.getIfAvailable()).thenReturn(credentials);
        when(credentials.usable(1L, PERSONAL)).thenReturn(true);
        when(options.unfilteredForAgent(any())).thenReturn(catalog(PROVIDER));
    }


    @Test
    @DisplayName("수명이 있는 선언은 그 일수로 만료를 보고, 수명이 없는 선언은 거절됐는지만 본다")
    void looksAtExpiryOnlyWithLifetime() {
        when(credentialBeans.getIfAvailable()).thenReturn(credentials);
        when(credentials.rejectedOrExpired(1L, PERSONAL, OptionalInt.of(365))).thenReturn(true);
        when(credentials.rejectedOrExpired(1L, PERSONAL, OptionalInt.empty())).thenReturn(false);

        for (Integer lifetimeDays : Arrays.asList(365, null)) {
            HermesModelProviderClient declared = mock(HermesModelProviderClient.class);
            when(declared.listProviders()).thenReturn(List.of(new ModelProviderDeclaration(
                PERSONAL, "구독", "구독 이름", PROVIDER, List.of(), List.of(), true,
                new ModelProviderDeclaration.Credential("^x$", lifetimeDays, null, null, List.of()))));
            ModelCategoryAvailability judged = new ModelCategoryAvailability(
                new ModelProviderDeclarations(declared, Clock.systemUTC()), options, credentialBeans);

            assertThat(judged.rejectedOrExpired(OWNER, PERSONAL)).isEqualTo(lifetimeDays != null);
        }
    }


    @Test
    @DisplayName("시작 뒤 선언을 한 번도 읽지 못하면 토큰 항목이 남은 에이전트의 공용 실행을 거절한다")
    void failsClosedForStoredCredentialUntilDeclarationsAreRead() {
        when(client.listProviders()).thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));
        when(credentialBeans.getIfAvailable()).thenReturn(credentials);
        when(credentials.containsAny(1L)).thenReturn(true);
        ModelVisibilityService visibility = mock(ModelVisibilityService.class);
        when(visibility.hidden()).thenReturn(HiddenModels.none());
        SharedModelPolicy shared = new SharedModelPolicy(visibility, options, availability, mock(ProfileModelDefaultsClient.class));
        ModelChoice choice = ModelChoice.of("anthropic", "claude-direct", null);

        assertThatThrownBy(() -> shared.requireRunnable(agent(1L), choice))
            .isInstanceOf(ApiException.class)
            .satisfies(ex -> assertThat(((ApiException)ex).code()).isEqualTo(ErrorCode.MODEL_PROVIDER_UNREADABLE));
        shared.requireRunnable(agent(null), choice);
        shared.requireRunnable(agent(2L), choice);
    }


    private static ModelOptions catalog(String provider) {
        return new ModelOptions(
            provider, "model", List.of(new HermesModelCatalog.Provider(provider, provider, List.of("model"), Map.of())), List.of());
    }


    private static Agent agent(Long owner) {
        return Agent.of("runner", "실행기", "runner-profile", "http://agent-runtime.test/p/runner", CostMode.API,
            CredentialScope.DEDICATED, owner);
    }


    private static ModelSetting setting(boolean enabled, boolean filled) {
        List<ModelSetting.Stop> tiers = Arrays.stream(ModelTier.values())
            .map(tier -> filled && tier == ModelTier.MEDIUM
                ? new ModelSetting.Stop(tier, null, "model", "high")
                : ModelSetting.Stop.empty(tier))
            .toList();
        return new ModelSetting(ModelSetting.emptyTiers(), null, HiddenModels.none(), null,
            Map.of(PERSONAL, new ModelSetting.PersonalCategory(enabled, tiers)));
    }
}
