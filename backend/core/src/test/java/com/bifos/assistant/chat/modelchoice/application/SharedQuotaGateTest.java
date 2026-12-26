package com.bifos.assistant.chat.modelchoice.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryChoice;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryUse;
import com.bifos.assistant.chat.modelchoice.application.dto.HiddenModels;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaDecision;
import com.bifos.assistant.chat.modelchoice.application.dto.StartKind;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.quota.application.DailyQuotaService;
import com.bifos.assistant.usage.quota.application.dto.DailyQuota;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** 시작 종류 표의 줄마다 오늘 한도를 다 쓴 상태의 판정 결과를 고정한다(docs/features/admin/usage-daily-quota/design.md 의 "시작 종류"). */
class SharedQuotaGateTest {

    private static final CurrentUser USER = new CurrentUser(1L, "member@example.com", "구성원", 10L, UserRole.MEMBER);
    private static final ResolvedModelTier SHARED = new ResolvedModelTier(ModelChoice.of("shared", "shared-deep", null), ModelTier.HIGH);

    private final DailyQuotaService quotas = mock(DailyQuotaService.class);
    private final ModelSettingStore settings = mock(ModelSettingStore.class);
    private final ModelTierService modelTiers = mock(ModelTierService.class);
    private final ModelCategoryAvailability availability = mock(ModelCategoryAvailability.class);
    private final ModelProviderDeclarations declarations = mock(ModelProviderDeclarations.class);
    private final Agent agent = mock(Agent.class);
    private final SharedQuotaGate gate = new SharedQuotaGate(quotas, settings, modelTiers, availability, declarations);


    @BeforeEach
    void setUp() {
        used(100);
        when(settings.read(10L)).thenReturn(new ModelSetting(stops(), ModelTier.HIGH, HiddenModels.none(), null, Map.of(
            "first", new ModelSetting.PersonalCategory(true, stops(stop(ModelTier.HIGH, "first-high"))),
            "second", new ModelSetting.PersonalCategory(true, stops(stop(ModelTier.MEDIUM, "second-mid"))))));
        when(declarations.current()).thenReturn(Optional.of(List.of(declaration("first"), declaration("second"))));
        when(modelTiers.startingChoice(USER)).thenReturn(new CategoryChoice(null, ModelTier.HIGH));
        when(availability.judge(any(), any(), any(), any())).thenReturn(CategoryUse.USABLE);
    }


    @ParameterizedTest(name = "{0}: 자기 구독이 있으면 {1}, 거절된 토큰뿐이면 {2}, 없으면 {3}")
    @CsvSource({
        "NEW_REQUEST, SWITCHED, SWITCHED, EXHAUSTED",
        "UNATTENDED, SWITCHED, EXHAUSTED, EXHAUSTED",
        "STARTER_SUGGESTION, EXHAUSTED, EXHAUSTED, EXHAUSTED",
        "CONTINUATION, KEPT, KEPT, KEPT",
        "PART_OF_RUN, KEPT, KEPT, KEPT",
        "DELEGATED_FROM_PERSONAL, EXHAUSTED, EXHAUSTED, EXHAUSTED",
        "EVALUATION, KEPT, KEPT, KEPT"
    })
    @DisplayName("한도를 다 쓴 사용자의 실행은 시작 종류마다 표대로 넘기거나 멈추거나 그대로 돈다")
    void decidesByStartKind(StartKind kind, SharedQuotaDecision.Outcome live, SharedQuotaDecision.Outcome rejected, SharedQuotaDecision.Outcome none) {
        assertThat(decide(kind).outcome()).isEqualTo(live);

        when(availability.rejectedOrExpired(any(), any())).thenReturn(true);
        assertThat(decide(kind).outcome()).isEqualTo(rejected);

        when(availability.judge(any(), any(), any(), any())).thenReturn(CategoryUse.NO_CREDENTIAL);
        assertThat(decide(kind).outcome()).isEqualTo(none);
    }


    @ParameterizedTest
    @EnumSource(StartKind.class)
    @DisplayName("한도가 남았으면 어느 시작 종류든 공용으로 돈다")
    void keepsWhenQuotaRemains(StartKind kind) {
        used(99);

        assertThat(decide(kind)).isEqualTo(SharedQuotaDecision.kept(SHARED));
    }


    @ParameterizedTest
    @EnumSource(StartKind.class)
    @DisplayName("이미 자기 구독으로 정한 실행은 한도를 읽지 않고 그대로 돈다")
    void keepsPersonalWithoutReadingQuota(StartKind kind) {
        ResolvedModelTier personal = new ResolvedModelTier(ModelChoice.of("first-provider", "first-high", null), ModelTier.HIGH, "first");

        assertThat(gate.decide(USER, agent, kind, personal)).isEqualTo(SharedQuotaDecision.kept(personal));
        verifyNoInteractions(quotas);
    }


    @Test
    @DisplayName("넘길 구독은 사용자 기본 범주가 먼저고 다음은 선언 순서이며, 고른 단계가 비었으면 그 범주의 기본 단계로 돈다")
    void prefersDefaultCategoryThenDeclarationOrder() {
        assertThat(decide(StartKind.NEW_REQUEST).model())
            .isEqualTo(new ResolvedModelTier(ModelChoice.of("first-provider", "first-high", null), ModelTier.HIGH, "first"));

        when(modelTiers.startingChoice(USER)).thenReturn(new CategoryChoice("second", ModelTier.MEDIUM));
        assertThat(decide(StartKind.NEW_REQUEST).model())
            .isEqualTo(new ResolvedModelTier(ModelChoice.of("second-provider", "second-mid", null), ModelTier.MEDIUM, "second"));

        when(availability.judge(any(), any(), any(), eq("second"))).thenReturn(CategoryUse.NOT_OFFERED);
        assertThat(decide(StartKind.NEW_REQUEST).model().category()).isEqualTo("first");
    }


    private SharedQuotaDecision decide(StartKind kind) {
        return gate.decide(USER, agent, kind, SHARED);
    }


    private void used(long micros) {
        when(quotas.today(List.of(1L))).thenReturn(Map.of(1L, new DailyQuota(micros, 100, false, 0, Instant.parse("2026-12-26T15:00:00Z"))));
    }


    private static ModelProviderDeclaration declaration(String id) {
        return new ModelProviderDeclaration(id, "구독", "구독 이름", id + "-provider", List.of(), List.of(), true);
    }


    private static ModelSetting.Stop stop(ModelTier tier, String model) {
        return new ModelSetting.Stop(tier, null, model, null);
    }


    private static List<ModelSetting.Stop> stops(ModelSetting.Stop... filled) {
        return Arrays.stream(ModelTier.values())
            .map(tier -> Arrays.stream(filled).filter(stop -> stop.tier() == tier).findFirst().orElse(ModelSetting.Stop.empty(tier)))
            .toList();
    }
}
