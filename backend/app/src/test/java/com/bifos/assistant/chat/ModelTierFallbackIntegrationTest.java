package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ModelSelectionMode;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.user.domain.GroupSetting;
import com.bifos.assistant.user.domain.GroupSettingId;
import com.bifos.assistant.user.infra.repository.GroupSettingRepository;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.chat.modelchoice.application.ModelOptionsService;
import com.bifos.assistant.chat.modelchoice.application.dto.HiddenModels;
import com.bifos.assistant.hermes.application.dto.HermesModelCatalog;
import com.bifos.assistant.hermes.infra.client.HermesModelClient;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** 고르지 않았거나 빈 칸을 고른 실행이 어느 모델을 적어 보내는지 실제 컨텍스트에서 확인한다. */
@BackendIntegrationTest
class ModelTierFallbackIntegrationTest {

    private static final Agent AGENT = Agent.of(
        "tier-test",
        "tier-test",
        "tier-test",
        "http://hermes.invalid",
        CostMode.SUBSCRIPTION,
        CredentialScope.SHARED_HOUSEHOLD,
        AgentVisibility.GROUP,
        null);

    private static final Long GROUP_ID = 9_000_000_002L;

    private static final CurrentUser USER = new CurrentUser(1L, "member@example.com", "사용자", GROUP_ID, UserRole.MEMBER);

    @Autowired
    HermesModelClient hermesModels;

    @Autowired
    ModelOptionsService options;

    @Autowired
    ModelTierService tiers;

    @Autowired
    ModelSettingStore store;

    @Autowired
    GroupSettingRepository settings;

    @Autowired
    TransactionTemplate transactions;


    @BeforeEach
    void clearLeftovers() {
        transactions.executeWithoutResult(status -> settings.deleteById(new GroupSettingId(GROUP_ID, GroupSetting.MODEL)));
    }


    @AfterEach
    void cleanUp() {
        transactions.executeWithoutResult(status -> settings.deleteById(new GroupSettingId(GROUP_ID, GroupSetting.MODEL)));
    }


    @Test
    @DisplayName("칸이 모두 빈 그룹은 profile 의 실제 기본 모델을 적어 보내고 칸 정의를 만들지 않는다")
    void emptyGroupNamesTheProfileDefault() {
        profileDefault(new HermesModelCatalog("provider-a", "model-default", List.of()));

        for (ModelTier tier : ModelTier.values()) {
            ResolvedModelTier direct = tiers.resolveTier(USER, tier, AGENT);
            ResolvedModelTier fromConversation = tiers.resolve(USER, choosing(tier), AGENT);

            assertThat(direct).isEqualTo(new ResolvedModelTier(ModelChoice.of("provider-a", "model-default", null), null));
            assertThat(fromConversation).isEqualTo(direct);
        }
        assertThat(settings.findById(new GroupSettingId(GROUP_ID, GroupSetting.MODEL))).isEmpty();
    }


    @Test
    @DisplayName("칸이 모두 비고 profile 에 실제 기본 모델도 없으면 모델을 비워 보내지 않고 거절한다")
    void refusesWhenNothingIsConfigured() {
        profileDefault(new HermesModelCatalog(null, null, List.of()));

        assertThatThrownBy(() -> tiers.resolve(USER, choosing(ModelTier.HIGH), AGENT))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MODEL_NOT_CONFIGURED));
    }


    @Test
    @DisplayName("고른 칸이 비었으면 그룹 기본 칸으로, 그룹 기본 칸도 비었으면 채운 첫 칸으로 돌고 실제로 돈 칸을 돌려준다")
    void emptyTierRunsOnTheFilledDefault() {
        profileDefault(new HermesModelCatalog(null, null, List.of()));
        save(ModelTier.HIGH, ModelTier.MEDIUM, ModelTier.HIGH);

        assertThat(tiers.resolve(USER, choosing(ModelTier.PRO), AGENT).tier()).isEqualTo(ModelTier.HIGH);

        save(ModelTier.PRO, ModelTier.MEDIUM, ModelTier.HIGH);
        ResolvedModelTier first = tiers.resolve(USER, choosing(ModelTier.PRO), AGENT);

        assertThat(first.tier()).isEqualTo(ModelTier.MEDIUM);
        assertThat(first.choice()).isEqualTo(ModelChoice.of("provider-a", "model-medium", null));
    }


    @Test
    @DisplayName("빈 칸 대신 돌 모델이 숨긴 모델이면 다음 칸으로 넘어가지 않고 거절한다")
    void hiddenDefaultIsRefusedInsteadOfMovingOn() {
        profileDefault(new HermesModelCatalog(null, null, List.of()));
        save(ModelTier.MEDIUM, ModelTier.MEDIUM, ModelTier.HIGH);
        store.saveHidden(GROUP_ID, new HiddenModels(List.of(new HiddenModels.Entry("provider-a", "model-medium"))));

        assertThatThrownBy(() -> tiers.resolve(USER, choosing(ModelTier.PRO), AGENT))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MODEL_HIDDEN));
    }


    @Test
    @DisplayName("provider 를 비운 옛 칸은 profile 에 실제 기본 provider 가 없으면 다른 칸으로 넘기지 않고 거절한다")
    void oldTierWithoutProviderIsRefused() {
        profileDefault(new HermesModelCatalog(null, null, List.of()));
        store.saveTiers(GROUP_ID, Arrays.stream(ModelTier.values())
            .map(tier -> new ModelSetting.Stop(tier, null, "model-old", null)).toList(), null);

        assertThatThrownBy(() -> tiers.resolve(USER, choosing(ModelTier.HIGH), AGENT))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MODEL_NOT_CONFIGURED));
    }


    private void profileDefault(HermesModelCatalog catalog) {
        when(hermesModels.readCatalog(any(), any())).thenReturn(catalog);
        when(hermesModels.readCatalog(any(), any(), anyBoolean())).thenReturn(catalog);
        options.invalidate(AGENT);
    }


    private void save(ModelTier groupDefault, ModelTier... filled) {
        List<ModelTier> named = List.of(filled);
        store.saveTiers(GROUP_ID, Arrays.stream(ModelTier.values())
            .map(tier -> named.contains(tier)
                ? new ModelSetting.Stop(tier, "provider-a", "model-" + tier.name().toLowerCase(), null)
                : new ModelSetting.Stop(tier, null, null, null))
            .toList(), groupDefault);
    }


    private static Conversation choosing(ModelTier tier) {
        Conversation conversation = mock(Conversation.class);
        when(conversation.modelSelectionMode()).thenReturn(ModelSelectionMode.TIER);
        when(conversation.modelTier()).thenReturn(tier);
        return conversation;
    }
}
