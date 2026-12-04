package com.bifos.assistant.admin.model;

import com.bifos.assistant.chat.modelchoice.application.EvaluationModelPins;
import com.bifos.assistant.chat.modelchoice.application.SharedModelPolicy;
import com.bifos.assistant.chat.modelchoice.application.ModelCategoryAvailability;
import com.bifos.assistant.chat.modelchoice.application.ModelCategoryChoices;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.FakeModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.GroupModelCatalogService;
import com.bifos.assistant.admin.model.application.GroupModelSettingService;
import com.bifos.assistant.chat.modelchoice.application.ModelOptionsService;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.ModelVisibilityService;
import com.bifos.assistant.chat.modelchoice.application.dto.GroupModelCatalog;
import com.bifos.assistant.chat.modelchoice.application.dto.GroupModelTiers;
import com.bifos.assistant.chat.modelchoice.application.dto.HiddenModels;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelTierOptions;
import com.bifos.assistant.admin.model.application.dto.PersonalCategoryInput;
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
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** 관리자가 공용 범주 이름과 개인 구독 범주 단계표를 읽고 저장하는 규칙을 본다(Claude 구독 스펙 REQ1, REQ16). */
class GroupModelSettingServiceTest {

    private static final String CLAUDE = "claude-subscription";
    private static final CurrentUser ADMIN = new CurrentUser(1L, "admin@example.com", "관리자", 10L, UserRole.ADMIN);
    private static final CurrentUser MEMBER = new CurrentUser(2L, "member@example.com", "사용자", 10L, UserRole.MEMBER);

    private final FakeModelSettingStore store = new FakeModelSettingStore();
    private final GroupModelCatalogService catalog = mock(GroupModelCatalogService.class);
    private final DeclarationAnswer answer = new DeclarationAnswer();
    private GroupModelSettingService service;


    @BeforeEach
    void setUp() {
        ModelVisibilityService visibility = mock(ModelVisibilityService.class);
        when(visibility.hiddenFor(10L)).thenReturn(HiddenModels.none());
        ModelTierService tiers = new ModelTierService(
            store, mock(AppUserRepository.class), mock(ModelOptionsService.class), visibility, catalog,
            mock(ModelCategoryAvailability.class), new ModelCategoryChoices(mock(ModelCategoryAvailability.class)), Clock.systemUTC(), mock(SharedModelPolicy.class), new EvaluationModelPins());
        service = new GroupModelSettingService(store, tiers, new ModelProviderDeclarations(answer, new TestClock()));
        when(catalog.catalogFor(10L)).thenReturn(new GroupModelCatalog(
            List.of(
                new HermesModelCatalog.Provider("openai-codex", "ChatGPT", List.of("fast"), Map.of()),
                new HermesModelCatalog.Provider("anthropic", "Anthropic", List.of("claude-direct"), Map.of())),
            ModelChoice.REASONING_EFFORTS));
    }


    @Test
    @DisplayName("이름을 정하지 않은 설정은 채운 첫 칸의 provider 를 이름 출처로 내고, 옛 정의나 빈 표면 출처가 없다")
    void nameSourceIsFirstFilledProvider() {
        store.tiers(
            ModelSetting.Stop.empty(ModelTier.INSTANT),
            new ModelSetting.Stop(ModelTier.MEDIUM, "openai-codex", "fast", "low"));
        assertThat(service.read(ADMIN).nameSource()).isEqualTo("openai-codex");
        assertThat(service.read(ADMIN).sharedName()).isNull();

        store.tiers(new ModelSetting.Stop(ModelTier.INSTANT, null, "legacy", "low"));
        assertThat(service.read(ADMIN).nameSource()).isNull();

        store.setting(ModelSetting.empty());
        assertThat(service.read(ADMIN).nameSource()).isNull();
    }


    @Test
    @DisplayName("관리자는 에이전트 없이 공용 칸을 읽고 provider 를 비운 칸은 비운 채 받는다")
    void adminReadsSharedTiersAsStored() {
        store.tiers(new ModelSetting.Stop(ModelTier.INSTANT, null, "legacy", "low")).defaultTier(ModelTier.INSTANT);

        GroupModelTiers result = service.read(ADMIN);

        assertThat(result.tiers()).extracting(ModelTierOptions.Tier::tier, ModelTierOptions.Tier::provider, ModelTierOptions.Tier::model)
            .startsWith(tuple(ModelTier.INSTANT, null, "legacy"));
        assertThat(result.groupDefaultTier()).isEqualTo(ModelTier.INSTANT);
    }


    @Test
    @DisplayName("관리자가 아니면 읽기와 저장 모두 FORBIDDEN 이고 값이 바뀌지 않는다")
    void memberIsForbidden() {
        assertCode(() -> service.read(MEMBER), ErrorCode.FORBIDDEN);
        assertCode(() -> service.save(MEMBER, shared(), null, "OpenAI", null), ErrorCode.FORBIDDEN);
        assertThat(store.saves()).isZero();
    }


    @Test
    @DisplayName("선언을 읽지 못했거나 없거나 설치할 수 없으면 켜는 저장을 거절한다")
    void turningOnNeedsInstallableDeclaration() {
        Map<String, PersonalCategoryInput> on = Map.of(CLAUDE, claude(true, "haiku", "low"));

        assertCode(() -> service.save(ADMIN, shared(), null, null, on), ErrorCode.VALIDATION_FAILED);
        assertThat(service.read(ADMIN).providersRead()).isFalse();

        answer.list = List.of();
        refresh();
        assertCode(() -> service.save(ADMIN, shared(), null, null, on), ErrorCode.VALIDATION_FAILED);
        assertThat(service.read(ADMIN).providersRead()).isTrue();
        assertThat(service.read(ADMIN).personal()).isEmpty();

        answer.list = List.of(declaration(false));
        refresh();
        assertCode(() -> service.save(ADMIN, shared(), null, null, on), ErrorCode.VALIDATION_FAILED);
        assertThat(store.saves()).isZero();
    }


    @Test
    @DisplayName("선언에 없는 모델이나 그 모델이 받지 않는 강도는 거절한다")
    void rejectsModelsOutsideDeclaration() {
        answer.list = List.of(declaration(true));

        assertCode(() -> service.save(ADMIN, shared(), null, null, Map.of(CLAUDE, claude(true, "unknown", "low"))),
            ErrorCode.VALIDATION_FAILED);
        assertCode(() -> service.save(ADMIN, shared(), null, null, Map.of(CLAUDE, claude(true, "haiku", "max"))),
            ErrorCode.VALIDATION_FAILED);
        assertThat(store.saves()).isZero();
    }


    @Test
    @DisplayName("Instant 에 Haiku, Medium 에 Sonnet 을 켜서 저장하면 다시 읽을 때 남는다")
    void savesPersonalCategory() {
        answer.list = List.of(declaration(true));
        List<ModelTierOptions.Tier> claudeTiers = emptyTiers();
        claudeTiers.set(0, new ModelTierOptions.Tier(ModelTier.INSTANT, null, null, "haiku", "low"));
        claudeTiers.set(1, new ModelTierOptions.Tier(ModelTier.MEDIUM, null, null, "sonnet", "high"));

        service.save(ADMIN, shared(), null, null, Map.of(CLAUDE, new PersonalCategoryInput(true, claudeTiers)));

        GroupModelTiers.PersonalCategoryView view = service.read(ADMIN).personal().getFirst();
        assertThat(view.id()).isEqualTo(CLAUDE);
        assertThat(view.categoryName()).isEqualTo("Claude");
        assertThat(view.enabled()).isTrue();
        assertThat(view.tiers()).extracting(ModelTierOptions.Tier::model).containsExactly("haiku", "sonnet", null, null, null);
        assertThat(view.tokenReaders()).containsExactly("anthropic");
        assertThat(store.current().usesLegacyShape()).isFalse();
    }


    @Test
    @DisplayName("이미 켜진 범주는 선언을 읽지 못하는 동안에도 공용 이름만 바꾸는 저장을 막지 않는다")
    void keepsEnabledCategoryWhileDeclarationsAreUnreadable() {
        store.setting(ModelSetting.empty().withPersonal(CLAUDE, new ModelSetting.PersonalCategory(true, stops("haiku", "low"))));

        service.save(ADMIN, shared(), null, "OpenAI", Map.of(CLAUDE, claude(true, "haiku", "low")));

        assertThat(store.current().sharedName()).isEqualTo("OpenAI");
        assertThat(store.current().personal().get(CLAUDE).enabled()).isTrue();
    }


    @Test
    @DisplayName("이름을 바꾸면 그대로 읽히고, 이름을 비우고 범주를 끄고 비우면 옛 모양으로 돌아간다")
    void namesAndRevertsToLegacyShape() {
        answer.list = List.of(declaration(true));
        service.save(ADMIN, shared(), null, "  OpenAI ", Map.of(CLAUDE, claude(true, "haiku", "low")));
        assertThat(service.read(ADMIN).sharedName()).isEqualTo("OpenAI");

        service.save(ADMIN, shared(), null, "", Map.of(CLAUDE, new PersonalCategoryInput(false, emptyTiers())));

        assertThat(store.current().sharedName()).isNull();
        assertThat(store.current().personal()).isEmpty();
        assertThat(store.current().usesLegacyShape()).isTrue();
    }


    @Test
    @DisplayName("새 칸이 없는 옛 화면의 저장은 이름과 범주를 지우지 않는다")
    void oldBodyKeepsNameAndCategories() {
        store.setting(ModelSetting.empty()
            .withSharedName("OpenAI")
            .withPersonal(CLAUDE, new ModelSetting.PersonalCategory(true, stops("haiku", "low"))));

        service.save(ADMIN, shared(), ModelTier.INSTANT, null, null);

        assertThat(store.current().sharedName()).isEqualTo("OpenAI");
        assertThat(store.current().personal()).containsKey(CLAUDE);
        assertThat(store.current().defaultTier()).isEqualTo(ModelTier.INSTANT);
    }


    @Test
    @DisplayName("선언이 있어도 개인 구독을 켜지 않은 그룹은 Anthropic 직접 호출 모델을 공용 단계로 저장하고 옛 모양으로 남긴다")
    void anthropicDirectModelStaysSelectable() {
        answer.list = List.of(declaration(true));
        List<ModelTierOptions.Tier> tiers = emptyTiers();
        tiers.set(0, new ModelTierOptions.Tier(ModelTier.INSTANT, null, "anthropic", "claude-direct", "low"));

        service.save(ADMIN, tiers, null, null, null);

        assertThat(service.read(ADMIN).tiers().getFirst().provider()).isEqualTo("anthropic");
        assertThat(service.read(ADMIN).tiers().getFirst().model()).isEqualTo("claude-direct");
        assertThat(store.current().usesLegacyShape()).isTrue();
    }


    @Test
    @DisplayName("공용 칸에 provider 를 직접 넣은 개인 구독 칸과 켰는데 빈 표는 거절한다")
    void rejectsMalformedPersonalTiers() {
        answer.list = List.of(declaration(true));
        List<ModelTierOptions.Tier> withProvider = emptyTiers();
        withProvider.set(0, new ModelTierOptions.Tier(ModelTier.INSTANT, null, "claude-subscription", "haiku", "low"));

        assertCode(() -> service.save(ADMIN, shared(), null, null, Map.of(CLAUDE, new PersonalCategoryInput(true, withProvider))),
            ErrorCode.VALIDATION_FAILED);
        assertCode(() -> service.save(ADMIN, shared(), null, null, Map.of(CLAUDE, new PersonalCategoryInput(true, emptyTiers()))),
            ErrorCode.VALIDATION_FAILED);
        assertCode(() -> service.save(ADMIN, shared(), null, "x".repeat(65), null), ErrorCode.VALIDATION_FAILED);
    }


    private void refresh() {
        // 선언 캐시는 30초 동안 남는다. 검사가 바꾼 답을 곧바로 읽게 비운다.
        ReflectionTestUtils.setField(answer.owner(service), "askedAt", null);
    }


    private static void assertCode(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call)
            .isInstanceOf(ApiException.class)
            .extracting(error -> ((ApiException)error).code())
            .isEqualTo(code);
    }


    private static ModelProviderDeclaration declaration(boolean installable) {
        return new ModelProviderDeclaration(
            CLAUDE,
            "Claude",
            "Claude 구독",
            "claude-subscription",
            List.of(
                new ModelProviderDeclaration.Model("haiku", "Haiku", List.of("low", "medium")),
                new ModelProviderDeclaration.Model("sonnet", "Sonnet", List.of("low", "high"))),
            List.of("anthropic"),
            installable);
    }


    private static PersonalCategoryInput claude(boolean enabled, String instantModel, String effort) {
        List<ModelTierOptions.Tier> tiers = emptyTiers();
        tiers.set(0, new ModelTierOptions.Tier(ModelTier.INSTANT, null, null, instantModel, effort));
        return new PersonalCategoryInput(enabled, tiers);
    }


    private static List<ModelSetting.Stop> stops(String instantModel, String effort) {
        List<ModelSetting.Stop> stops = new ArrayList<>(ModelSetting.emptyTiers());
        stops.set(0, new ModelSetting.Stop(ModelTier.INSTANT, null, instantModel, effort));
        return stops;
    }


    /** 저장된 공용 칸과 같은 다섯 칸이다. 바뀐 칸이 없어 그룹 목록을 읽지 않는다. */
    private List<ModelTierOptions.Tier> shared() {
        return store.current().tiers().stream()
            .map(stop -> new ModelTierOptions.Tier(stop.tier(), null, stop.provider(), stop.model(), stop.reasoningEffort()))
            .toList();
    }


    private static List<ModelTierOptions.Tier> emptyTiers() {
        return new ArrayList<>(Arrays.stream(ModelTier.values())
            .map(tier -> new ModelTierOptions.Tier(tier, null, null, null, null))
            .toList());
    }


    /** 검사가 정한 선언 목록을 답한다. null 이면 대시보드가 답하지 않은 것이다. */
    private static final class DeclarationAnswer implements HermesModelProviderClient {
        private List<ModelProviderDeclaration> list;


        @Override
        public List<ModelProviderDeclaration> listProviders() {
            if (list == null) {
                throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "unavailable");
            }
            return list;
        }


        ModelProviderDeclarations owner(GroupModelSettingService service) {
            return (ModelProviderDeclarations)ReflectionTestUtils.getField(service, "declarations");
        }
    }
}
