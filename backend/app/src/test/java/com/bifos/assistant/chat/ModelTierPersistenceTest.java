package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.dto.HiddenModels;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelTierOptions;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.user.domain.entity.InstallationSetting;
import com.bifos.assistant.user.infra.repository.InstallationSettingRepository;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** 모델 설정이 {@code installation_setting} 의 {@code MODEL} 줄 하나로 저장되고 다시 읽히는지 실제 저장소에서 본다. */
@BackendIntegrationTest
class ModelTierPersistenceTest {

    private static final Agent AGENT = Agent.of(
        "tier-test",
        "tier-test",
        "tier-test",
        "http://hermes.invalid",
        CostMode.SUBSCRIPTION,
        CredentialScope.SHARED_HOUSEHOLD,
        null);

    private static final Long GROUP_ID = 9_000_000_001L;

    private static final String MODEL_ID = InstallationSetting.MODEL;

    @Autowired
    ModelTierService tiers;

    @Autowired
    ModelSettingStore store;

    @Autowired
    InstallationSettingRepository settings;

    @Autowired
    TransactionTemplate transactions;


    @AfterEach
    void cleanUp() {
        transactions.executeWithoutResult(status -> settings.deleteById(MODEL_ID));
    }


    @Test
    @DisplayName("줄이 없으면 다섯 칸이 모두 빈 설정으로 읽히고 읽기만으로는 줄을 만들지 않는다")
    void missingRowReadsAsEmptySetting() {
        ModelSetting setting = store.read();

        assertThat(setting.tiers()).extracting(ModelSetting.Stop::tier).containsExactly(ModelTier.values());
        assertThat(setting.tiers()).allMatch(ModelSetting.Stop::isEmpty);
        assertThat(setting.defaultTier()).isNull();
        assertThat(setting.hidden().isEmpty()).isTrue();
        assertThat(settings.findById(MODEL_ID)).isEmpty();
    }


    @Test
    @DisplayName("칸과 숨김을 따로 저장해도 한 줄에 함께 남고 서로의 값을 덮지 않는다")
    void tiersAndHiddenShareOneRow() {
        store.saveHidden(new HiddenModels(List.of(new HiddenModels.Entry("provider-a", null))));
        store.saveTiers(stops("example-fast", "example-deep"), ModelTier.HIGH);
        store.saveTiers(stops("example-deep", "example-fast"), ModelTier.INSTANT);

        ModelSetting setting = store.read();
        assertThat(setting.tiers()).extracting(ModelSetting.Stop::model)
            .containsExactly("example-deep", "example-fast", "example-fast", null, null);
        assertThat(setting.defaultTier()).isEqualTo(ModelTier.INSTANT);
        assertThat(setting.hidden().entries()).containsExactly(new HiddenModels.Entry("provider-a", null));
        InstallationSetting row = settings.findById(MODEL_ID).orElseThrow();
        assertThat(row.settingValue()).contains("\"version\":2");
        assertThat(row.updatedAt()).isNotNull();
    }


    @Test
    @DisplayName("공용 이름과 개인 구독 범주는 버전 2 로 한 줄에 남고, 둘을 지워도 버전 2 로 쓴다")
    void namedAndPersonalSettingRoundTrips() {
        store.saveTiers(stops("example-fast", "example-deep"), ModelTier.HIGH);
        List<ModelSetting.Stop> claude = new ArrayList<>(ModelSetting.emptyTiers());
        claude.set(0, new ModelSetting.Stop(ModelTier.INSTANT, null, "claude-haiku-5-5", "low"));

        store.update(current -> current
            .withSharedName("OpenAI")
            .withPersonal("claude-subscription", new ModelSetting.PersonalCategory(true, claude)));

        ModelSetting setting = store.read();
        assertThat(setting.sharedName()).isEqualTo("OpenAI");
        assertThat(setting.personal().get("claude-subscription").tiers().getFirst().model()).isEqualTo("claude-haiku-5-5");
        assertThat(setting.tiers()).extracting(ModelSetting.Stop::model)
            .containsExactly("example-fast", "example-deep", "example-fast", null, null);
        assertThat(settings.findById(MODEL_ID).orElseThrow().settingValue()).contains("\"version\":2");

        store.update(current -> current.withSharedName(null).withPersonal("claude-subscription", null));

        assertThat(settings.findById(MODEL_ID).orElseThrow().settingValue()).contains("\"version\":2");
        assertThat(store.read().sharedName()).isNull();
        assertThat(store.read().personal()).isEmpty();
        assertThat(store.read().defaultTier()).isEqualTo(ModelTier.HIGH);
    }


    @Test
    @DisplayName("모르는 버전의 설정 줄은 빈 설정으로 보지 않고 오류로 올린다")
    void unknownVersionIsAnError() {
        transactions.executeWithoutResult(status -> settings.save(InstallationSetting.of(InstallationSetting.MODEL, "{\"version\":99,\"tiers\":[],\"defaultTier\":null,\"hidden\":[]}",
            Instant.parse("2026-11-01T00:00:00Z"))));

        assertThatThrownBy(() -> store.read()).isInstanceOf(IllegalStateException.class);
    }


    @Test
    @DisplayName("관리자가 비어 있는 다섯 칸을 저장하면 목록을 읽지 않고 저장되며 profile 의 실제 기본 모델로 해석한다")
    void storedEmptyDefinitionsUseProfileDefaults() {
        CurrentUser admin = new CurrentUser(1L, "admin@example.com", "관리자", GROUP_ID, UserRole.ADMIN);
        List<ModelTierOptions.Tier> fallback = Arrays.stream(ModelTier.values())
            .map(tier -> new ModelTierOptions.Tier(tier, null, null, null, null))
            .toList();

        tiers.saveGroup(admin, fallback, ModelTier.MEDIUM);
        ResolvedModelTier resolved = tiers.resolveTier(ModelTier.INSTANT, AGENT);
        ModelTierOptions options = tiers.optionsFor(admin, AGENT);

        assertThat(resolved.tier()).as("비어 있는 칸으로 돌았다고 적지 않는다").isNull();
        assertThat(resolved.choice()).isEqualTo(ModelChoice.of("example-provider", "example-model", null));
        assertThat(options.tiers()).as("빈 칸은 고르는 목록에 싣지 않는다").isEmpty();
        assertThat(options.groupDefaultTier()).isEqualTo(ModelTier.MEDIUM);
        assertThat(settings.findById(MODEL_ID)).isPresent();
    }


    @Test
    @DisplayName("한 관리자가 저장한 단계표와 기본 단계를 그룹이 다른 사용자도 똑같이 본다")
    void usersOfOtherGroupsSeeTheSameSetting() {
        List<ModelSetting.Stop> stops = new ArrayList<>(ModelSetting.emptyTiers());
        stops.set(ModelTier.HIGH.ordinal(), new ModelSetting.Stop(ModelTier.HIGH, "example-provider", "example-model", "high"));
        store.saveTiers(stops, ModelTier.HIGH);

        ModelTierOptions same = tiers.optionsFor(new CurrentUser(3L, "same@example.com", "같은 그룹 사용자", GROUP_ID, UserRole.MEMBER), AGENT);
        ModelTierOptions other = tiers.optionsFor(new CurrentUser(2L, "member@example.com", "사용자", GROUP_ID + 1, UserRole.MEMBER), AGENT);

        assertThat(other.tiers()).isNotEmpty().isEqualTo(same.tiers());
        assertThat(other.groupDefaultTier()).isEqualTo(ModelTier.HIGH);

        store.saveTiers(stops, ModelTier.MEDIUM);

        assertThat(tiers.optionsFor(new CurrentUser(2L, "member@example.com", "사용자", GROUP_ID + 1, UserRole.MEMBER), AGENT).groupDefaultTier())
            .as("이미 읽은 사용자도 저장 바로 뒤에 새 값을 본다").isEqualTo(ModelTier.MEDIUM);
    }


    private static List<ModelSetting.Stop> stops(String instantModel, String mediumModel) {
        return List.of(
            new ModelSetting.Stop(ModelTier.INSTANT, "openai-codex", instantModel, "low"),
            new ModelSetting.Stop(ModelTier.MEDIUM, "openai-codex", mediumModel, "medium"),
            new ModelSetting.Stop(ModelTier.HIGH, "openai-codex", "example-fast", "high"),
            ModelSetting.Stop.empty(ModelTier.EXTRA_HIGH),
            ModelSetting.Stop.empty(ModelTier.PRO));
    }
}
