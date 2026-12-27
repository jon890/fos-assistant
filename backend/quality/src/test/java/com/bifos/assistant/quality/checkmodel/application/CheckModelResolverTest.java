package com.bifos.assistant.quality.checkmodel.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelchoice.application.ModelCategoryAvailability;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryUse;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.quality.checkmodel.application.dto.CheckModel;
import com.bifos.assistant.quality.checkmodel.application.dto.CheckModelChoice;
import com.bifos.assistant.quality.domain.type.CheckReason;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.user.application.service.InstallationSettingStore;
import com.bifos.assistant.user.domain.entity.InstallationSetting;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 관리자가 정한 범주와 단계의 저장, 그리고 확인을 시작할 때 실제 모델이나 돌지 못하는 까닭으로 바꾸는 판정을 본다. */
class CheckModelResolverTest {

    private static final String CATEGORY = "personal-sub";
    private static final CurrentUser EVALUATION = new CurrentUser(7L, "evaluation@quality.invalid", "평가 사용자", 1L, UserRole.MEMBER);

    private final Map<String, String> rows = new HashMap<>();
    private final ModelSettingStore models = mock(ModelSettingStore.class);
    private final ModelCategoryAvailability availability = mock(ModelCategoryAvailability.class);
    private final Agent primary = mock(Agent.class);
    private CheckModelSettings settings;
    private CheckModelResolver resolver;


    @BeforeEach
    void setUp() {
        InstallationSettingStore store = mock(InstallationSettingStore.class);
        when(store.read(anyLong(), anyString())).thenAnswer(call -> Optional.ofNullable(rows.get(call.<String>getArgument(1))));
        doAnswer(call -> rows.put(call.getArgument(1), call.getArgument(2))).when(store).write(anyLong(), anyString(), anyString());
        List<ModelSetting.Stop> tiers = new ArrayList<>(ModelSetting.emptyTiers());
        tiers.set(ModelTier.MEDIUM.ordinal(), new ModelSetting.Stop(ModelTier.MEDIUM, null, "m1", "low"));
        when(models.read(1L)).thenReturn(new ModelSetting(ModelSetting.emptyTiers(), null, ModelSetting.empty().hidden(), null,
            Map.of(CATEGORY, new ModelSetting.PersonalCategory(true, tiers), "off", new ModelSetting.PersonalCategory(false, tiers))));
        when(availability.declaration(CATEGORY)).thenReturn(Optional.of(new ModelProviderDeclaration(CATEGORY, "개인 구독", "개인 구독 이름",
            "personal-provider", List.of(new ModelProviderDeclaration.Model("m1", "M1", List.of("low"))), List.of(), true)));
        when(availability.judge(eq(EVALUATION), eq(primary), any(), eq(CATEGORY))).thenReturn(CategoryUse.USABLE);
        settings = new CheckModelSettings(store, models);
        resolver = new CheckModelResolver(settings, models, availability);
    }


    @Test
    @DisplayName("정하지 않았거나 비웠으면 고정하지도 막지도 않는다")
    void unchosenIsShared() {
        assertThat(resolver.resolve(EVALUATION, primary)).isEqualTo(CheckModel.shared());

        settings.choose(1L, new CheckModelChoice(CATEGORY, ModelTier.MEDIUM));
        settings.clear(1L);

        assertThat(settings.read(1L)).isEmpty();
        assertThat(resolver.resolve(EVALUATION, primary)).isEqualTo(CheckModel.shared());
    }


    @Test
    @DisplayName("정한 범주와 단계는 그룹 단계표의 모델로 바뀌고, 저장된 값에는 모델 이름이 없다")
    void chosenTierBecomesModel() {
        settings.choose(1L, new CheckModelChoice(CATEGORY, ModelTier.MEDIUM));

        assertThat(resolver.resolve(EVALUATION, primary)).isEqualTo(new CheckModel(ModelChoice.of("personal-provider", "m1", "low"), null));
        assertThat(rows.get(InstallationSetting.DEPLOY_CHECK_MODEL)).doesNotContain("m1");
    }


    @ParameterizedTest(name = "{0}, 거절됨 {1}")
    @CsvSource(nullValues = "NULL", textBlock = """
        USABLE, true, MODEL_CREDENTIAL_REJECTED
        NOT_AUTHENTICATED, false, NULL
        NO_CREDENTIAL, false, MODEL_CREDENTIAL_MISSING
        NOT_OFFERED, false, MODEL_UNAVAILABLE
        UNREADABLE, false, MODEL_UNAVAILABLE
        """)
    @DisplayName("정한 범주를 쓸 수 없으면 공용으로 넘기지 않고 까닭을 준다")
    void unusableCategoryIsBlocked(CategoryUse use, boolean rejected, CheckReason blocked) {
        settings.choose(1L, new CheckModelChoice(CATEGORY, ModelTier.MEDIUM));
        when(availability.judge(eq(EVALUATION), eq(primary), any(), eq(CATEGORY))).thenReturn(use);
        when(availability.rejectedOrExpired(EVALUATION, CATEGORY)).thenReturn(rejected);

        CheckModel model = resolver.resolve(EVALUATION, primary);

        assertThat(model.blocked()).isEqualTo(blocked);
        assertThat(model.pinned() || model.blocked() != null).isTrue();
    }


    @Test
    @DisplayName("저장된 값을 읽지 못하면 공용으로 돌지 않고 MODEL_UNAVAILABLE 이다")
    void unreadableSettingIsBlocked() {
        rows.put(InstallationSetting.DEPLOY_CHECK_MODEL, "{broken");

        assertThat(resolver.resolve(EVALUATION, primary)).isEqualTo(new CheckModel(null, CheckReason.MODEL_UNAVAILABLE));
    }


    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({"off, MEDIUM", "personal-sub, PRO", "unknown, MEDIUM"})
    @DisplayName("꺼진 범주, 빈 단계, 없는 범주는 저장을 거절하고 앞 값을 그대로 둔다")
    void rejectsUnusableChoice(String category, ModelTier tier) {
        assertThatThrownBy(() -> settings.choose(1L, new CheckModelChoice(category, tier))).isInstanceOf(ApiException.class);

        assertThat(rows).isEmpty();
    }
}
