package com.bifos.assistant.admin.model.application;

import com.bifos.assistant.admin.model.application.dto.PersonalCategoryInput;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.dto.GroupModelTiers;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelTierOptions;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 관리자가 그룹의 범주별 단계표를 읽고 저장한다(ADR-20261201 / personal-subscription).
 *
 * <p>공용 범주의 칸은 {@link ModelTierService#validatedTiers} 가 지금 규칙대로 검사한다. 개인 구독 범주의 칸은 provider 를
 * 비우고 선언의 모델과 강도에서만 고른다. 바뀐 칸만 선언과 비교하므로, 선언을 읽지 못해도 끄거나 비우는 저장은 된다.
 * 켜는 저장만 선언이 있고 Hermes 에 설치할 수 있을 때 받는다.
 *
 * <p>저장 요청의 공용 이름과 개인 구독 범주는 null 이면 저장된 값을 그대로 둔다. 옛 화면이 보내는 본문이 그 값을
 * 지우지 않게 한다. 범주를 끄고 칸을 모두 비우면 그 범주를 뺀다.
 */
@Service
@RequiredArgsConstructor
public class GroupModelSettingService {

    static final int NAME_MAX_LENGTH = 64;

    private final ModelSettingStore settings;
    private final ModelTierService modelTiers;
    private final ModelProviderDeclarations declarations;


    /**
     * 관리자가 고칠 범주별 단계표다. 에이전트 없이 읽는다. 관리자가 대화를 시작할 수 없는 에이전트만 있어도 읽는다.
     *
     * @throws ApiException {@code FORBIDDEN}. 관리자가 아닐 때
     */
    public GroupModelTiers read(CurrentUser admin) {
        requireAdmin(admin);
        ModelSetting setting = settings.read(admin.groupId());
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
                views(stored == null ? ModelSetting.emptyTiers() : stored.tiers()),
                declaration.models(),
                declaration.tokenReaders()));
        }
        setting.personal().forEach((id, stored) -> {
            if (personal.stream().noneMatch(view -> view.id().equals(id))) {
                personal.add(new GroupModelTiers.PersonalCategoryView(
                    id, id, false, false, stored.enabled(), views(stored.tiers()), List.of(), List.of()));
            }
        });
        return new GroupModelTiers(
            views(setting.tiers()),
            setting.defaultTier(),
            setting.sharedName(),
            nameSource(setting.tiers()),
            known.isPresent(),
            List.copyOf(personal));
    }


    /**
     * 공용 칸 다섯, 그룹 기본 칸, 공용 이름, 개인 구독 범주를 한 번에 저장한다. 검사는 트랜잭션 밖에서 끝낸다.
     *
     * @param sharedName null 이면 그대로 둔다. 빈 글이면 이름을 지운다
     * @param personal null 이면 모든 범주를 그대로 둔다. 담은 범주만 바꾼다
     * @throws ApiException {@code FORBIDDEN}. 관리자가 아닐 때. {@code VALIDATION_FAILED}. 칸이나 이름이 맞지 않거나, 선언에
     * 없는 모델이거나, 켤 수 없는 범주를 켤 때. 공용 칸의 예외는 {@link ModelTierService#saveGroup} 과 같다
     */
    public void save(
        CurrentUser user,
        List<ModelTierOptions.Tier> tiers,
        ModelTier defaultTier,
        String sharedName,
        Map<String, PersonalCategoryInput> personal) {
        requireAdmin(user);
        List<ModelSetting.Stop> shared = modelTiers.validatedTiers(user, tiers);
        String name = sharedName == null ? null : normalizeName(sharedName);
        ModelSetting stored = settings.read(user.groupId());
        Map<String, ModelSetting.PersonalCategory> changes = new LinkedHashMap<>();
        if (personal != null) {
            personal.forEach((id, input) -> changes.put(id, validated(id, input, stored.personal().get(id))));
        }
        settings.update(user.groupId(), current -> {
            ModelSetting next = current.withTiers(shared, defaultTier);
            if (sharedName != null) {
                next = next.withSharedName(name);
            }
            for (Map.Entry<String, ModelSetting.PersonalCategory> change : changes.entrySet()) {
                next = next.withPersonal(change.getKey(), change.getValue());
            }
            return next;
        });
    }


    /** 범주 하나를 검사해 저장할 값을 만든다. 끄고 모두 비웠으면 null 이다(범주를 뺀다). */
    private ModelSetting.PersonalCategory validated(
        String id, PersonalCategoryInput input, ModelSetting.PersonalCategory stored) {
        if (id == null || id.isBlank() || id.length() > NAME_MAX_LENGTH || input == null || input.tiers() == null) {
            throw invalid("invalid personal model category");
        }
        List<ModelSetting.Stop> stops = stopsOf(input.tiers());
        List<ModelSetting.Stop> before = stored == null ? ModelSetting.emptyTiers() : stored.tiers();
        Optional<ModelProviderDeclaration> declaration = declarations.find(id);
        for (ModelSetting.Stop stop : stops) {
            ModelSetting.Stop old = before.get(stop.tier().ordinal());
            boolean changed = !Objects.equals(stop.model(), old.model())
                || !Objects.equals(stop.reasoningEffort(), old.reasoningEffort());
            if (changed && !stop.isEmpty()) {
                boolean offered = declaration
                    .flatMap(it -> it.model(stop.model()))
                    .map(model -> model.efforts().contains(stop.reasoningEffort()))
                    .orElse(false);
                if (!offered) {
                    throw invalid("the selected model is not in the provider declaration");
                }
            }
        }
        boolean turningOn = input.enabled() && (stored == null || !stored.enabled());
        if (turningOn && !declaration.map(ModelProviderDeclaration::installable).orElse(false)) {
            throw invalid("the provider is not installable in Hermes");
        }
        ModelSetting.PersonalCategory category = new ModelSetting.PersonalCategory(input.enabled(), stops);
        if (input.enabled() && !category.hasFilledTier()) {
            throw invalid("an enabled category needs at least one tier");
        }
        return input.enabled() || category.hasFilledTier() ? category : null;
    }


    /** 칸 다섯을 차례대로 만든다. provider 는 비어야 하고 모델과 강도는 함께 있거나 함께 없다. */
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
                if (blankToNull(tier.provider()) != null || (model == null) != (effort == null)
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
