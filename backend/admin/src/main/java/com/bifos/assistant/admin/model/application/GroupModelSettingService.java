package com.bifos.assistant.admin.model.application;

import com.bifos.assistant.admin.model.application.dto.AddedModelChange;
import com.bifos.assistant.admin.model.application.dto.PersonalCategoryInput;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryChoice;
import com.bifos.assistant.chat.modelchoice.application.dto.GroupModelTiers;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSource;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelTierOptions;
import com.bifos.assistant.chat.modelchoice.application.dto.PersonalModelsChanged;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * 관리자가 그룹의 범주별 단계표를 읽고 저장한다(ADR-20261201 / personal-subscription).
 *
 * <p>공용 범주의 칸은 {@link ModelTierService#validatedTiers} 가 지금 규칙대로 검사한다. 개인 구독 범주의 칸은 provider 를
 * 비우고 선언의 모델과 강도에서만 고른다. 바뀐 칸만 선언과 비교하므로, 선언을 읽지 못해도 끄거나 비우는 저장은 된다.
 * 켜는 저장만 선언이 있고 Hermes 에 설치할 수 있을 때 받는다.
 *
 * <p>저장 요청의 공용 이름과 개인 구독 범주는 null 이면 저장된 값을 그대로 둔다. 옛 화면이 보내는 본문이 그 값을
 * 지우지 않게 한다. 범주를 끄고 칸과 추가한 모델 이름을 모두 비우면 그 범주를 뺀다.
 *
 * <p>추가한 모델 이름은 {@link #changeAddedModel} 만 바꾼다. 단계표 저장은 이름을 받지 않으므로 서로의 값을 덮지 않는다.
 *
 * <p>목록에 없는 모델은 관리자가 이름으로 추가한다(새 Claude 모델 고르기 스펙 REQ2). 이름의 형식만 보고 그 모델이 실제로 있는지는
 * 보지 않는다. 없는 모델은 실행이 거절될 때 관리자에게 알린다.
 */
@Service
@RequiredArgsConstructor
public class GroupModelSettingService {

    static final int NAME_MAX_LENGTH = 64;
    static final int ADDED_MODELS_MAX = 20;

    private final ModelSettingStore settings;
    private final ModelTierService modelTiers;
    private final ModelProviderDeclarations declarations;
    private final ApplicationEventPublisher publisher;


    /**
     * 관리자가 고칠 범주별 단계표다. 에이전트 없이 읽는다. 관리자가 대화를 시작할 수 없는 에이전트만 있어도 읽는다.
     *
     * @throws ApiException {@code FORBIDDEN}. 관리자가 아닐 때
     */
    public GroupModelTiers read(CurrentUser admin) {
        requireAdmin(admin);
        ModelSetting setting = settings.read();
        Optional<List<ModelProviderDeclaration>> known = declarations.current();
        List<GroupModelTiers.PersonalCategoryView> personal = new ArrayList<>();
        for (ModelProviderDeclaration declaration : known.orElse(List.of())) {
            ModelSetting.PersonalCategory stored = setting.personal().get(declaration.id());
            personal.add(new GroupModelTiers.PersonalCategoryView(
                declaration.id(),
                declaration.categoryName(),
                true,
                declaration.installable(),
                stored != null && stored.enabled(),
                personalViews(stored == null ? ModelSetting.emptyTiers() : stored.tiers(), declaration),
                candidates(declaration, addedOf(stored)),
                declaration.tokenReaders(),
                declaration.modelsRead(),
                declaration.catalog() == null ? null : declaration.catalog().runtimeVersion(),
                declaration.omittedModels(),
                addedOf(stored)));
        }
        setting.personal().forEach((id, stored) -> {
            if (personal.stream().noneMatch(view -> view.id().equals(id))) {
                personal.add(new GroupModelTiers.PersonalCategoryView(
                    id, id, false, false, stored.enabled(), views(stored.tiers()),
                    stored.addedModels().stream().map(model -> GroupModelTiers.Model.added(model, model)).toList(), List.of(),
                    false, null, List.of(), stored.addedModels()));
            }
        });
        return new GroupModelTiers(
            views(setting.tiers()),
            setting.defaultTier(),
            setting.defaultCategory(),
            setting.sharedName(),
            nameSource(setting.tiers()),
            known.isPresent(),
            List.copyOf(personal));
    }


    /**
     * 공용 칸 다섯, 그룹 기본 범주와 칸, 공용 이름, 개인 구독 범주를 한 번에 저장한다. 바깥에 묻는 일은 설정을 잠그기 전에 끝낸다.
     *
     * @param groupDefault 그룹 기본 범주와 칸. null 이거나 칸이 비었으면 그룹 기본을 비운다
     * @param sharedName null 이면 그대로 둔다. 빈 글이면 이름을 지운다
     * @param personal null 이면 모든 범주를 그대로 둔다. 담은 범주만 바꾼다
     * @throws ApiException {@code FORBIDDEN}. 관리자가 아닐 때. {@code VALIDATION_FAILED}. 칸이나 이름이 맞지 않거나, 선언에
     * 없는 모델이거나, 켤 수 없는 범주를 켜거나, 꺼진 범주나 빈 칸을 그룹 기본으로 고를 때. 공용 칸의 예외는 {@link ModelTierService#saveGroup} 과 같다
     */
    public void save(
        CurrentUser user,
        List<ModelTierOptions.Tier> tiers,
        CategoryChoice groupDefault,
        String sharedName,
        Map<String, PersonalCategoryInput> personal) {
        requireAdmin(user);
        List<ModelSetting.Stop> shared = modelTiers.validatedTiers(user, tiers);
        String name = sharedName == null ? null : normalizeName(sharedName);
        ModelSetting stored = settings.read();
        Map<String, PersonalCategoryInput> changes = personal == null ? Map.of() : personal;
        // 선언은 Hermes 에 물을 수 있어 설정을 잠그기 전에 읽어 둔다
        Map<String, Optional<ModelProviderDeclaration>> declared = new HashMap<>();
        changes.forEach((id, input) -> {
            declared.put(id, declarations.find(id));
            validated(id, input, stored.personal().get(id), declared.get(id));
        });
        settings.update(current -> {
            ModelSetting next = current.withTiers(shared, current.defaultTier());
            if (sharedName != null) {
                next = next.withSharedName(name);
            }
            for (Map.Entry<String, PersonalCategoryInput> change : changes.entrySet()) {
                String id = change.getKey();
                // 앞의 검사와 잠금 사이에 다른 저장이 이름을 추가하거나 지웠을 수 있어, 잠그고 읽은 값으로 다시 정한다
                next = next.withPersonal(id, validated(id, change.getValue(), current.personal().get(id), declared.get(id)));
            }
            return next.withGroupDefault(validatedDefault(current, next, groupDefault));
        });
        if (!changes.isEmpty()) {
            publisher.publishEvent(new PersonalModelsChanged());
        }
    }


    /**
     * 개인 구독 범주에 모델 이름 하나만 추가하거나 지운다. 잠그고 읽은 목록에 더하거나 빼므로, 그사이 저장된 단계표와 다른 이름이
     * 남는다. 이미 있는 이름을 추가하거나 없는 이름을 지우면 값이 그대로다.
     *
     * @throws ApiException {@code FORBIDDEN}. 관리자가 아닐 때. {@code VALIDATION_FAILED}. 이름의 형식이 틀렸거나, 개수 상한을
     * 넘거나, 단계가 쓰는 이름을 지울 때. {@code MODEL_NO_IMAGE_INPUT} 과 {@code MODEL_NO_TEXT_OUTPUT}. 선언이 그 까닭으로
     * 목록에서 뺀 모델을 추가할 때
     */
    public void changeAddedModel(CurrentUser user, String categoryId, AddedModelChange change, String model) {
        requireAdmin(user);
        requireCategoryId(categoryId);
        String name = model.strip();
        // 선언은 Hermes 에 물을 수 있어 설정을 잠그기 전에 읽어 둔다
        Optional<ModelProviderDeclaration> declaration = declarations.find(categoryId);
        settings.update(current -> {
            ModelSetting.PersonalCategory stored = current.personal()
                .getOrDefault(categoryId, new ModelSetting.PersonalCategory(false, ModelSetting.emptyTiers()));
            List<String> names = switch (change) {
                case ADD -> withAdded(stored.addedModels(), name, declaration);
                case REMOVE -> withoutAdded(stored.addedModels(), name, stored.tiers(), declaration);
            };
            return current.withPersonal(
                categoryId, keptOrNull(new ModelSetting.PersonalCategory(stored.enabled(), stored.tiers(), names)));
        });
        publisher.publishEvent(new PersonalModelsChanged());
    }


    /**
     * 저장할 그룹 기본이다. 새로 고른 쌍은 이번 저장을 마친 설정에서 켜진 범주의 채운 칸이어야 한다. 저장된 쌍을 그대로 보내면 받는다.
     * 그래야 관리자가 그룹 기본으로 고른 범주를 끌 수 있다. 끈 동안은 {@link ModelSetting#groupDefault()} 가 공용 범주로 돌린다.
     */
    private static CategoryChoice validatedDefault(ModelSetting current, ModelSetting next, CategoryChoice requested) {
        ModelTier tier = requested == null ? null : requested.tier();
        String category = requested == null ? null : blankToNull(requested.category());
        if (tier == null) {
            if (category != null) {
                throw invalid("a group default category needs a tier");
            }
            return new CategoryChoice(null, null);
        }
        CategoryChoice choice = new CategoryChoice(category, tier);
        if (!choice.equals(new CategoryChoice(current.defaultCategory(), current.defaultTier())) && !next.selectable(choice)) {
            throw invalid("the group default must be a filled tier of an enabled category");
        }
        return choice;
    }


    /** 끄고 칸과 추가한 이름을 모두 비운 범주는 null 이다(범주를 뺀다). */
    private static ModelSetting.PersonalCategory keptOrNull(ModelSetting.PersonalCategory category) {
        return category.enabled() || category.hasFilledTier() || !category.addedModels().isEmpty() ? category : null;
    }


    private static void requireCategoryId(String id) {
        if (id == null || id.isBlank() || id.length() > NAME_MAX_LENGTH) {
            throw invalid("invalid personal model category");
        }
    }


    /** 범주 하나를 검사해 저장할 값을 만든다. 끄고 모두 비웠으면 null 이다(범주를 뺀다). */
    private ModelSetting.PersonalCategory validated(
        String id, PersonalCategoryInput input, ModelSetting.PersonalCategory stored, Optional<ModelProviderDeclaration> declaration) {
        requireCategoryId(id);
        if (input == null || input.tiers() == null) {
            throw invalid("invalid personal model category");
        }
        List<ModelSetting.Stop> stops = stopsOf(input.tiers());
        List<ModelSetting.Stop> before = stored == null ? ModelSetting.emptyTiers() : stored.tiers();
        List<String> added = addedOf(stored);
        for (ModelSetting.Stop stop : stops) {
            ModelSetting.Stop old = before.get(stop.tier().ordinal());
            boolean changed = !Objects.equals(stop.model(), old.model())
                || !Objects.equals(stop.reasoningEffort(), old.reasoningEffort());
            if (changed && !stop.isEmpty() && !offered(stop, declaration, added)) {
                throw invalid("the selected model or effort is not offered in this category");
            }
        }
        boolean turningOn = input.enabled() && (stored == null || !stored.enabled());
        if (turningOn && !declaration.map(ModelProviderDeclaration::installable).orElse(false)) {
            throw invalid("the provider is not installable in Hermes");
        }
        ModelSetting.PersonalCategory category = new ModelSetting.PersonalCategory(input.enabled(), stops, added);
        if (input.enabled() && !category.hasFilledTier()) {
            throw invalid("an enabled category needs at least one tier");
        }
        return keptOrNull(category);
    }


    /** 고를 수 있는 모델이고 그 모델이 받는 강도인가. 선언을 읽지 못했으면 새 값을 받지 않는다. */
    private static boolean offered(ModelSetting.Stop stop, Optional<ModelProviderDeclaration> declaration, List<String> added) {
        return declaration.stream()
            .flatMap(it -> candidates(it, added).stream())
            .anyMatch(model -> model.id().equals(stop.model()) && model.accepts(stop.reasoningEffort()));
    }


    /** 이름을 하나 더한 목록이다. 이미 있으면 그대로다. 새 이름만 선언의 형식으로 확인한다. */
    private static List<String> withAdded(List<String> stored, String name, Optional<ModelProviderDeclaration> declaration) {
        if (stored.contains(name)) {
            return stored;
        }
        if (stored.size() >= ADDED_MODELS_MAX) {
            throw invalid("too many added models");
        }
        if (name.length() > ModelChoice.MODEL_MAX_LENGTH || !declaration.map(it -> it.acceptsModelId(name)).orElse(false)) {
            throw invalid("an added model name does not match the provider's format");
        }
        declaration.flatMap(it -> it.omission(name)).ifPresent(GroupModelSettingService::requireAddable);
        List<String> next = new ArrayList<>(stored);
        next.add(name);
        return next;
    }


    /** 목록에서 뺀 까닭이 추가도 막는가. 사진 지원을 확인하지 못한 모델은 새로 나온 모델일 수 있어 받는다. */
    private static void requireAddable(ModelProviderDeclaration.ModelOmission reason) {
        switch (reason) {
            case NO_IMAGE_INPUT -> throw new ApiException(ErrorCode.MODEL_NO_IMAGE_INPUT, "the model does not accept images");
            case NO_TEXT_OUTPUT -> throw new ApiException(ErrorCode.MODEL_NO_TEXT_OUTPUT, "the model does not answer with text");
            case UNKNOWN -> {
            }
        }
    }


    /** 이름을 하나 뺀 목록이다. 단계가 쓰는 이름은 지우지 못한다. 목록에도 있는 이름은 지워도 후보로 남으므로 막지 않는다. */
    private static List<String> withoutAdded(
        List<String> stored, String name, List<ModelSetting.Stop> stops, Optional<ModelProviderDeclaration> declaration) {
        if (!stored.contains(name)) {
            return stored;
        }
        boolean used = stops.stream().anyMatch(stop -> name.equals(stop.model()));
        if (used && declaration.flatMap(it -> it.model(name)).isEmpty()) {
            throw invalid("a model used by a tier cannot be removed");
        }
        return stored.stream().filter(model -> !model.equals(name)).toList();
    }


    private static List<String> addedOf(ModelSetting.PersonalCategory stored) {
        return stored == null ? List.of() : stored.addedModels();
    }


    /** 고를 수 있는 모델이다. 추가한 이름이 목록에도 있으면 목록의 것 하나만 둔다. */
    private static List<GroupModelTiers.Model> candidates(ModelProviderDeclaration declaration, List<String> added) {
        List<GroupModelTiers.Model> result = new ArrayList<>();
        for (ModelProviderDeclaration.Model model : declaration.models()) {
            result.add(new GroupModelTiers.Model(model.id(), declaration.modelLabel(model.id()), model.efforts(), ModelSource.LISTED));
        }
        added.stream()
            .filter(model -> declaration.model(model).isEmpty())
            .forEach(model -> result.add(GroupModelTiers.Model.added(model, declaration.modelLabel(model))));
        return List.copyOf(result);
    }


    /** 칸 다섯을 차례대로 만든다. provider 는 비어야 하고 강도만 있는 칸은 없다. 강도를 비운 모델은 {@link #offered} 가 본다. */
    private static List<ModelSetting.Stop> stopsOf(List<ModelTierOptions.Tier> tiers) {
        if (tiers.size() != ModelTier.values().length || tiers.stream().anyMatch(tier -> tier == null || tier.tier() == null)
            || tiers.stream().map(ModelTierOptions.Tier::tier).distinct().count() != ModelTier.values().length) {
            throw invalid("all model tiers must be supplied exactly once");
        }
        return tiers.stream()
            .sorted(Comparator.comparing(ModelTierOptions.Tier::tier))
            .map(tier -> {
                String model = blankToNull(tier.model());
                String effort = blankToNull(tier.reasoningEffort());
                if (blankToNull(tier.provider()) != null || (model == null && effort != null)
                    || (model != null && model.length() > ModelChoice.MODEL_MAX_LENGTH)) {
                    throw invalid("invalid personal model tier definition");
                }
                return new ModelSetting.Stop(tier.tier(), null, model, effort);
            })
            .toList();
    }


    /** 채운 첫 칸의 provider 다. 그 칸이 provider 를 비운 옛 정의이거나 모든 칸이 비었으면 null 이다. */
    private static String nameSource(List<ModelSetting.Stop> tiers) {
        return tiers.stream().filter(stop -> !stop.isEmpty()).findFirst().map(ModelSetting.Stop::provider).orElse(null);
    }


    private static List<ModelTierOptions.Tier> views(List<ModelSetting.Stop> stops) {
        return stops.stream()
            .map(stop -> new ModelTierOptions.Tier(
                stop.tier(), ModelTierService.labelOf(stop.tier()), stop.provider(), stop.model(), stop.reasoningEffort()))
            .toList();
    }


    private static List<ModelTierOptions.Tier> personalViews(
        List<ModelSetting.Stop> stops, ModelProviderDeclaration declaration) {
        return stops.stream()
            .map(stop -> new ModelTierOptions.Tier(
                stop.tier(), ModelTierService.labelOf(stop.tier()), stop.provider(), stop.model(),
                declaration.modelLabel(stop.model()), stop.reasoningEffort()))
            .toList();
    }


    private static String normalizeName(String value) {
        String stripped = value.strip();
        if (stripped.length() > NAME_MAX_LENGTH) {
            throw invalid("the shared category name is too long");
        }
        return stripped.isEmpty() ? null : stripped;
    }


    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }


    private static void requireAdmin(CurrentUser user) {
        if (!user.isAdmin()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "this action is limited to the group admin");
        }
    }


    private static ApiException invalid(String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, message);
    }
}
