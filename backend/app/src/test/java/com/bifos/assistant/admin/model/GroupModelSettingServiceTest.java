package com.bifos.assistant.admin.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.admin.model.application.GroupModelSettingService;
import com.bifos.assistant.admin.model.application.dto.AddedModelChange;
import com.bifos.assistant.admin.model.application.dto.PersonalCategoryInput;
import com.bifos.assistant.chat.FakeModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.EvaluationModelPins;
import com.bifos.assistant.chat.modelchoice.application.GroupModelCatalogService;
import com.bifos.assistant.chat.modelchoice.application.ModelCategoryAvailability;
import com.bifos.assistant.chat.modelchoice.application.ModelCategoryChoices;
import com.bifos.assistant.chat.modelchoice.application.ModelOptionsService;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.ModelVisibilityService;
import com.bifos.assistant.chat.modelchoice.application.SharedModelPolicy;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryChoice;
import com.bifos.assistant.chat.modelchoice.application.dto.GroupModelCatalog;
import com.bifos.assistant.chat.modelchoice.application.dto.GroupModelTiers;
import com.bifos.assistant.chat.modelchoice.application.dto.HiddenModels;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSource;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelTierOptions;
import com.bifos.assistant.chat.modelchoice.application.dto.PersonalModelsChanged;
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
import java.util.stream.IntStream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

/** 관리자가 공용 범주 이름과 개인 구독 범주 단계표를 읽고 저장하는 규칙을 본다(Claude 구독 스펙 REQ1, REQ16). */
class GroupModelSettingServiceTest {

    private static final String CLAUDE = "claude-subscription";
    private static final CurrentUser ADMIN = new CurrentUser(1L, "admin@example.com", "관리자", 10L, UserRole.ADMIN);
    private static final CurrentUser MEMBER = new CurrentUser(2L, "member@example.com", "사용자", 10L, UserRole.MEMBER);

    private final FakeModelSettingStore store = new FakeModelSettingStore();
    private final GroupModelCatalogService catalog = mock(GroupModelCatalogService.class);
    private final DeclarationAnswer answer = new DeclarationAnswer();
    private final ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
    private GroupModelSettingService service;


    @BeforeEach
    void setUp() {
        ModelVisibilityService visibility = mock(ModelVisibilityService.class);
        when(visibility.hidden()).thenReturn(HiddenModels.none());
        ModelTierService tiers = new ModelTierService(
            store, mock(AppUserRepository.class), mock(ModelOptionsService.class), visibility, catalog,
            mock(ModelCategoryAvailability.class), new ModelCategoryChoices(mock(ModelCategoryAvailability.class)), Clock.systemUTC(), mock(SharedModelPolicy.class), mock(EvaluationModelPins.class));
        service = new GroupModelSettingService(store, tiers, new ModelProviderDeclarations(answer, new TestClock()), publisher);
        when(catalog.catalog()).thenReturn(new GroupModelCatalog(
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
    @DisplayName("이름을 바꾸면 그대로 읽히고, 이름을 비우고 범주를 끄고 비우면 이름과 범주가 없어진다")
    void namesAndClearsCategories() {
        answer.list = List.of(declaration(true));
        service.save(ADMIN, shared(), null, "  OpenAI ", Map.of(CLAUDE, claude(true, "haiku", "low")));
        assertThat(service.read(ADMIN).sharedName()).isEqualTo("OpenAI");

        service.save(ADMIN, shared(), null, "", Map.of(CLAUDE, new PersonalCategoryInput(false, emptyTiers())));

        assertThat(store.current().sharedName()).isNull();
        assertThat(store.current().personal()).isEmpty();
    }


    @Test
    @DisplayName("새 칸이 없는 옛 화면의 저장은 이름과 범주를 지우지 않는다")
    void oldBodyKeepsNameAndCategories() {
        store.setting(ModelSetting.empty()
            .withSharedName("OpenAI")
            .withPersonal(CLAUDE, new ModelSetting.PersonalCategory(true, stops("haiku", "low"))));
        store.tiers(new ModelSetting.Stop(ModelTier.INSTANT, "openai-codex", "fast", "low"));

        service.save(ADMIN, shared(), new CategoryChoice(null, ModelTier.INSTANT), null, null);

        assertThat(store.current().sharedName()).isEqualTo("OpenAI");
        assertThat(store.current().personal()).containsKey(CLAUDE);
        assertThat(store.current().defaultTier()).isEqualTo(ModelTier.INSTANT);
    }


    @Test
    @DisplayName("선언이 있어도 개인 구독을 켜지 않은 그룹은 Anthropic 직접 호출 모델을 공용 단계로 저장하고 개인 범주를 만들지 않는다")
    void anthropicDirectModelStaysSelectable() {
        answer.list = List.of(declaration(true));
        List<ModelTierOptions.Tier> tiers = emptyTiers();
        tiers.set(0, new ModelTierOptions.Tier(ModelTier.INSTANT, null, "anthropic", "claude-direct", "low"));

        service.save(ADMIN, tiers, null, null, null);

        assertThat(service.read(ADMIN).tiers().getFirst().provider()).isEqualTo("anthropic");
        assertThat(service.read(ADMIN).tiers().getFirst().model()).isEqualTo("claude-direct");
        assertThat(store.current().personal()).isEmpty();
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


    @Test
    @DisplayName("목록에 없는 모델을 이름으로 추가하면 직접 추가로 보이고, 강도 없이도 단계에 저장되며, 옛 버전 이름이 새 이름으로 바뀌지 않는다")
    void addsModelByName() {
        answer.list = List.of(catalogDeclaration());

        add(" claude-opus-5-5 ");
        verify(publisher).publishEvent(new PersonalModelsChanged());
        saveClaude("claude-opus-5-5", null);

        GroupModelTiers.PersonalCategoryView view = service.read(ADMIN).personal().getFirst();
        assertThat(view.models()).extracting(GroupModelTiers.Model::id, GroupModelTiers.Model::label, GroupModelTiers.Model::source)
            .containsExactly(
                tuple("claude-sonnet-5-6", "Sonnet 5.6", ModelSource.LISTED),
                tuple("claude-haiku-4-5-20251001", "Haiku 4.5", ModelSource.LISTED),
                tuple("claude-opus-5-5", "Opus 5.5", ModelSource.ADDED));
        assertThat(view.models().getLast().efforts()).isEqualTo(ModelChoice.REASONING_EFFORTS);
        assertThat(view.tiers().getFirst()).isEqualTo(
            new ModelTierOptions.Tier(ModelTier.INSTANT, "Instant", null, "claude-opus-5-5", "Opus 5.5", null));
        assertThat(view.addedModels()).containsExactly("claude-opus-5-5");
        assertThat(view.modelsRead()).isTrue();
        assertThat(view.runtimeVersion()).isEqualTo("2.1.355");
    }


    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"gpt-5", "claude opus", "Claude-Opus-5-5", "claude-", ""})
    @DisplayName("형식이 틀린 이름은 추가되지 않는다")
    void rejectsMalformedName(String name) {
        answer.list = List.of(catalogDeclaration());

        assertCode(() -> add(name), ErrorCode.VALIDATION_FAILED);
        assertThat(store.current().personal()).isEmpty();
        verifyNoInteractions(publisher);
    }


    @Test
    @DisplayName("길이나 개수 상한을 넘는 이름과, 이름 규칙을 모르는 옛 선언에 추가하는 이름은 거절한다")
    void rejectsTooManyOrTooLongNames() {
        answer.list = List.of(catalogDeclaration());
        assertCode(() -> add("claude-" + "x".repeat(ModelChoice.MODEL_MAX_LENGTH)), ErrorCode.VALIDATION_FAILED);
        IntStream.range(0, 20).forEach(number -> add("claude-x-" + number));
        assertCode(() -> add("claude-x-20"), ErrorCode.VALIDATION_FAILED);
        add("claude-x-0");
        assertThat(addedNames()).hasSize(20);

        store.setting(ModelSetting.empty());
        answer.list = List.of(declaration(true));
        refresh();
        assertCode(() -> add("claude-opus-5-5"), ErrorCode.VALIDATION_FAILED);
    }


    @Test
    @DisplayName("관리자가 아니면 이름을 추가하지도 지우지도 못한다")
    void memberCannotChangeNames() {
        answer.list = List.of(catalogDeclaration());

        for (AddedModelChange change : AddedModelChange.values()) {
            assertCode(() -> service.changeAddedModel(MEMBER, CLAUDE, change, "claude-opus-5-5"), ErrorCode.FORBIDDEN);
        }
        assertThat(store.saves()).isZero();
    }


    @Test
    @DisplayName("단계가 쓰는 추가 이름은 지울 수 없고, 단계에서 빼면 후보로 남았다가 지울 수 있다")
    void removesOnlyUnusedNames() {
        answer.list = List.of(catalogDeclaration());
        add("claude-opus-5-5");
        saveClaude("claude-opus-5-5", "high");

        assertCode(() -> remove("claude-opus-5-5"), ErrorCode.VALIDATION_FAILED);

        saveClaude("claude-sonnet-5-6", "low");
        assertThat(addedNames()).containsExactly("claude-opus-5-5");

        remove("claude-opus-5-5");
        assertThat(addedNames()).isEmpty();
        remove("claude-opus-5-5");
        assertThat(store.current().personal().get(CLAUDE).tiers().getFirst().model()).isEqualTo("claude-sonnet-5-6");
    }


    @Test
    @DisplayName("추가한 이름이 나중에 목록에 나타나면 후보는 목록의 것 한 줄만 보이고, 단계가 쓰고 있어도 추가 이름을 지울 수 있다")
    void showsOneRowWhenListed() {
        answer.list = List.of(catalogDeclaration());
        store.setting(ModelSetting.empty().withPersonal(
            CLAUDE, new ModelSetting.PersonalCategory(true, stops("claude-sonnet-5-6", "low"), List.of("claude-sonnet-5-6"))));

        assertThat(service.read(ADMIN).personal().getFirst().models())
            .filteredOn(model -> model.id().equals("claude-sonnet-5-6"))
            .extracting(GroupModelTiers.Model::source).containsExactly(ModelSource.LISTED);
        remove("claude-sonnet-5-6");
        assertThat(addedNames()).isEmpty();
    }


    @Test
    @DisplayName("강도를 받지 않는 모델은 강도를 비워야 저장되고, 강도를 받는 모델은 비우면 거절한다")
    void savesModelWithoutEffort() {
        answer.list = List.of(catalogDeclaration());
        String haiku = "claude-haiku-4-5-20251001";

        assertCode(() -> saveClaude(haiku, "low"), ErrorCode.VALIDATION_FAILED);
        assertCode(() -> saveClaude("claude-sonnet-5-6", null), ErrorCode.VALIDATION_FAILED);
        saveClaude(haiku, null);

        assertThat(store.current().personal().get(CLAUDE).tiers().getFirst())
            .isEqualTo(new ModelSetting.Stop(ModelTier.INSTANT, null, haiku, null));
    }


    @Test
    @DisplayName("사진을 받지 않거나 글로 답하지 않는 모델은 까닭을 알리며 추가를 거절하고, 사진 지원을 모르는 모델은 추가한다")
    void rejectsAddedModelByOmission() {
        answer.list = List.of(new ModelProviderDeclaration(CLAUDE, "Claude", "Claude 구독", "claude-subscription", List.of(), List.of(), true,
            null, null, List.of(), new ModelProviderDeclaration.ModelCatalog(true, null, "^claude-[a-z0-9]+(-[a-z0-9]+)*$", "claude-", List.of(
                new ModelProviderDeclaration.OmittedModel("claude-text", ModelProviderDeclaration.ModelOmission.NO_IMAGE_INPUT),
                new ModelProviderDeclaration.OmittedModel("claude-image", ModelProviderDeclaration.ModelOmission.NO_TEXT_OUTPUT),
                new ModelProviderDeclaration.OmittedModel("claude-new", ModelProviderDeclaration.ModelOmission.UNKNOWN)))));

        assertCode(() -> add("claude-text"), ErrorCode.MODEL_NO_IMAGE_INPUT);
        assertCode(() -> add("claude-image"), ErrorCode.MODEL_NO_TEXT_OUTPUT);
        assertThat(store.current().personal()).isEmpty();
        add("claude-new");
        add("claude-unlisted");

        assertThat(addedNames()).containsExactly("claude-new", "claude-unlisted");
        assertThat(service.read(ADMIN).personal().getFirst().omittedModels()).extracting(ModelProviderDeclaration.OmittedModel::id)
            .containsExactly("claude-text", "claude-image", "claude-new");
    }


    @Test
    @DisplayName("쓰던 모델이 목록에서 사라지거나 목록을 읽지 못해도 다른 값을 저장할 때 그 모델이 그대로 남는다")
    void keepsModelMissingFromList() {
        answer.list = List.of(new ModelProviderDeclaration(CLAUDE, "Claude", "Claude 구독", "claude-subscription", List.of(), List.of(), true,
            null, null, List.of(), new ModelProviderDeclaration.ModelCatalog(false, null, "^claude-[a-z0-9]+(-[a-z0-9]+)*$", "claude-")));
        store.setting(ModelSetting.empty().withPersonal(
            CLAUDE, new ModelSetting.PersonalCategory(true, stops("claude-sonnet-5-6", "high"))));

        add("claude-opus-9-9");
        service.save(ADMIN, shared(), null, "공용", Map.of(CLAUDE, claude(true, "claude-sonnet-5-6", "high")));

        GroupModelTiers.PersonalCategoryView view = service.read(ADMIN).personal().getFirst();
        assertThat(view.tiers().getFirst().model()).isEqualTo("claude-sonnet-5-6");
        assertThat(view.tiers().getFirst().modelLabel()).isEqualTo("Sonnet 5.6");
        assertThat(view.modelsRead()).isFalse();
        assertThat(view.models()).extracting(GroupModelTiers.Model::id).containsExactly("claude-opus-9-9");
    }


    @Test
    @DisplayName("꺼진 빈 범주에도 이름을 추가할 수 있고, 끄고 비워 저장해도 이름이 있으면 남고, 이름까지 지우면 범주가 없어진다")
    void keepsAddedNamesWhenTurnedOff() {
        answer.list = List.of(catalogDeclaration());
        add("claude-opus-5-5");
        service.save(ADMIN, shared(), null, null, Map.of(CLAUDE, new PersonalCategoryInput(false, emptyTiers())));
        assertThat(addedNames()).containsExactly("claude-opus-5-5");

        remove("claude-opus-5-5");
        assertThat(store.current().personal()).isEmpty();
    }


    @Test
    @DisplayName("이름 하나를 추가하거나 지우는 사이 다른 관리자가 저장한 단계표와 이름은 옛 값으로 돌아가지 않는다")
    void keepsSettingsSavedWhileChangingOneName() {
        answer.list = List.of(catalogDeclaration());
        store.tiers(new ModelSetting.Stop(ModelTier.INSTANT, "openai-codex", "fast", "low"));
        saveClaude("claude-sonnet-5-6", "low");
        store.beforeNextUpdate(() -> {
            add("claude-opus-9-9");
            service.save(ADMIN, shared(), new CategoryChoice(null, ModelTier.INSTANT), "공용",
                Map.of(CLAUDE, claude(true, "claude-sonnet-5-6", "high")));
        });

        add("claude-opus-5-5");

        assertThat(addedNames()).containsExactly("claude-opus-9-9", "claude-opus-5-5");
        assertThat(store.current().personal().get(CLAUDE).tiers().getFirst().reasoningEffort()).isEqualTo("high");
        assertThat(store.current().sharedName()).isEqualTo("공용");
        assertThat(store.current().defaultTier()).isEqualTo(ModelTier.INSTANT);

        store.beforeNextUpdate(() -> add("claude-opus-7-7"));
        remove("claude-opus-9-9");

        assertThat(addedNames()).containsExactly("claude-opus-5-5", "claude-opus-7-7");
    }


    @Test
    @DisplayName("이름을 지우는 사이 다른 관리자가 그 이름을 단계에 쓰면 지우지 않고 거절한다")
    void rejectsRemovalWhenNameBecomesUsed() {
        answer.list = List.of(catalogDeclaration());
        add("claude-opus-5-5");
        store.beforeNextUpdate(() -> saveClaude("claude-opus-5-5", "high"));

        assertCode(() -> remove("claude-opus-5-5"), ErrorCode.VALIDATION_FAILED);

        assertThat(addedNames()).containsExactly("claude-opus-5-5");
    }


    @Test
    @DisplayName("단계표 저장은 그 사이 다른 관리자가 추가한 이름을 지우지 않는다")
    void keepsNamesAddedByOverlappingSave() {
        answer.list = List.of(catalogDeclaration());
        saveClaude("claude-sonnet-5-6", "low");
        store.beforeNextUpdate(() -> add("claude-opus-5-5"));

        saveClaude("claude-sonnet-5-6", "high");

        assertThat(addedNames()).containsExactly("claude-opus-5-5");
        assertThat(store.current().personal().get(CLAUDE).tiers().getFirst().reasoningEffort()).isEqualTo("high");
    }


    @Test
    @DisplayName("범주를 끄고 비우는 사이 다른 관리자가 이름을 추가하면 범주를 빼지 않고 그 이름을 남긴다")
    void keepsCategoryWhenNameIsAddedWhileTurningOff() {
        answer.list = List.of(catalogDeclaration());
        saveClaude("claude-sonnet-5-6", "low");
        store.beforeNextUpdate(() -> add("claude-opus-5-5"));

        service.save(ADMIN, shared(), null, null, Map.of(CLAUDE, new PersonalCategoryInput(false, emptyTiers())));

        assertThat(store.current().personal().get(CLAUDE).enabled()).isFalse();
        assertThat(addedNames()).containsExactly("claude-opus-5-5");
    }


    @Test
    @DisplayName("켜진 범주의 채운 단계는 그룹 기본으로 저장되고 다시 읽으면 범주와 단계가 한 쌍으로 나온다")
    void savesGroupDefaultWithCategory() {
        answer.list = List.of(declaration(true));

        service.save(ADMIN, shared(), new CategoryChoice(CLAUDE, ModelTier.INSTANT), null, Map.of(CLAUDE, claude(true, "haiku", "low")));

        assertThat(service.read(ADMIN).groupDefaultCategory()).isEqualTo(CLAUDE);
        assertThat(service.read(ADMIN).groupDefaultTier()).isEqualTo(ModelTier.INSTANT);
        assertThat(store.current().groupDefault()).isEqualTo(new CategoryChoice(CLAUDE, ModelTier.INSTANT));
    }


    @Test
    @DisplayName("꺼진 범주나 모르는 범주, 비워 둔 단계, 단계 없는 범주는 그룹 기본으로 새로 고를 수 없다")
    void rejectsUnselectableGroupDefault() {
        answer.list = List.of(declaration(true));
        Map<String, PersonalCategoryInput> off = Map.of(CLAUDE, claude(false, "haiku", "low"));
        Map<String, PersonalCategoryInput> on = Map.of(CLAUDE, claude(true, "haiku", "low"));

        assertCode(() -> service.save(ADMIN, shared(), new CategoryChoice(CLAUDE, ModelTier.INSTANT), null, off), ErrorCode.VALIDATION_FAILED);
        assertCode(() -> service.save(ADMIN, shared(), new CategoryChoice("unknown", ModelTier.INSTANT), null, on), ErrorCode.VALIDATION_FAILED);
        assertCode(() -> service.save(ADMIN, shared(), new CategoryChoice(CLAUDE, ModelTier.PRO), null, on), ErrorCode.VALIDATION_FAILED);
        assertCode(() -> service.save(ADMIN, shared(), new CategoryChoice(null, ModelTier.PRO), null, on), ErrorCode.VALIDATION_FAILED);
        assertCode(() -> service.save(ADMIN, shared(), new CategoryChoice(CLAUDE, null), null, on), ErrorCode.VALIDATION_FAILED);
        assertThat(store.current().defaultTier()).isNull();
    }


    @Test
    @DisplayName("그룹 기본으로 고른 범주를 끄는 저장은 받고 저장된 값은 남으며, 끈 동안은 공용 범주가 기본이고 다시 켜면 돌아온다")
    void turningOffDefaultCategoryFallsBackToShared() {
        answer.list = List.of(declaration(true));
        CategoryChoice chosen = new CategoryChoice(CLAUDE, ModelTier.INSTANT);
        service.save(ADMIN, shared(), chosen, null, Map.of(CLAUDE, claude(true, "haiku", "low")));

        service.save(ADMIN, shared(), chosen, null, Map.of(CLAUDE, claude(false, "haiku", "low")));

        assertThat(service.read(ADMIN).groupDefaultCategory()).isEqualTo(CLAUDE);
        assertThat(store.current().groupDefault()).isEqualTo(new CategoryChoice(null, ModelTier.INSTANT));

        service.save(ADMIN, shared(), chosen, null, Map.of(CLAUDE, claude(true, "haiku", "low")));

        assertThat(store.current().groupDefault()).isEqualTo(chosen);
    }


    private void add(String name) {
        service.changeAddedModel(ADMIN, CLAUDE, AddedModelChange.ADD, name);
    }


    private void remove(String name) {
        service.changeAddedModel(ADMIN, CLAUDE, AddedModelChange.REMOVE, name);
    }


    private void saveClaude(String instantModel, String effort) {
        service.save(ADMIN, shared(), null, null, Map.of(CLAUDE, claude(true, instantModel, effort)));
    }


    private List<String> addedNames() {
        return store.current().personal().get(CLAUDE).addedModels();
    }


    private static ModelProviderDeclaration catalogDeclaration() {
        return new ModelProviderDeclaration(CLAUDE, "Claude", "Claude 구독", "claude-subscription",
            List.of(
                new ModelProviderDeclaration.Model("claude-sonnet-5-6", "Sonnet", List.of("low", "high")),
                new ModelProviderDeclaration.Model("claude-haiku-4-5-20251001", "Haiku", List.of())),
            List.of(), true, null, null, List.of(),
            new ModelProviderDeclaration.ModelCatalog(true, "2.1.355", "^claude-[a-z0-9]+(-[a-z0-9]+)*$", "claude-"));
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
