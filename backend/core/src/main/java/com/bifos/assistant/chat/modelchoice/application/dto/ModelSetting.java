package com.bifos.assistant.chat.modelchoice.application.dto;

import com.bifos.assistant.model.domain.type.ModelTier;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 설치 전체의 모델 설정이다. {@code installation_setting} 의 {@code MODEL} 줄 하나에 담긴다(ADR-20261101 / model-setting).
 *
 * <p>범주는 공용 하나와 provider 선언마다 개인 구독 하나다(ADR-20261201 / personal-subscription). {@link #tiers()} 는
 * 공용 범주의 단계표다.
 *
 * @param tiers 공용 범주의 칸 다섯. {@link ModelTier} 선언 차례이고 칸마다 하나다
 * @param defaultTier 그룹 기본 칸. 모든 범주가 함께 쓴다. 없으면 null
 * @param defaultCategory 관리자가 저장한 그룹 기본 범주. null 이면 공용이다. 실행은 이 값 대신 {@link #groupDefault()} 를 읽는다
 * @param hidden 관리자가 숨긴 provider 와 모델
 * @param sharedName 관리자가 정한 공용 범주 이름. 정하지 않았으면 null 이고 화면이 첫 칸의 provider 로 이름을 만든다
 * @param personal 선언 id 마다 개인 구독 범주. 둔 적이 없으면 비었다
 */
public record ModelSetting(
    List<Stop> tiers,
    ModelTier defaultTier,
    String defaultCategory,
    HiddenModels hidden,
    String sharedName,
    Map<String, PersonalCategory> personal) {

    /**
     * 칸 하나가 가리키는 값이다. 셋이 모두 null 이면 빈 칸이다.
     *
     * @param provider null 이면 요청한 에이전트의 기본 provider 로 돈다. 옮겨 온 정의에만 있다. 개인 구독 범주의 칸은 늘
     * null 이고 provider 는 선언이 정한다
     */
    public record Stop(ModelTier tier, String provider, String model, String reasoningEffort) {

        public static Stop empty(ModelTier tier) {
            return new Stop(tier, null, null, null);
        }


        public boolean isEmpty() {
            return provider == null && model == null && reasoningEffort == null;
        }
    }

    /**
     * 개인 구독 범주 하나다.
     *
     * @param enabled 관리자가 켰는가
     * @param tiers 칸 다섯. provider 는 비어 있다. 모델이 있어도 강도는 null 일 수 있다
     * @param addedModels 관리자가 추가한 모델 이름. 단계에서 빼도 후보로 남는다
     */
    public record PersonalCategory(boolean enabled, List<Stop> tiers, List<String> addedModels) {

        public PersonalCategory {
            tiers = List.copyOf(tiers);
            addedModels = List.copyOf(addedModels);
        }


        public PersonalCategory(boolean enabled, List<Stop> tiers) {
            this(enabled, tiers, List.of());
        }


        public boolean hasFilledTier() {
            return tiers.stream().anyMatch(stop -> !stop.isEmpty());
        }
    }


    public ModelSetting {
        tiers = List.copyOf(tiers);
        personal = personal == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(personal));
    }


    public ModelSetting(List<Stop> tiers, ModelTier defaultTier, HiddenModels hidden) {
        this(tiers, defaultTier, hidden, null, Map.of());
    }


    /** 그룹 기본 범주가 공용인 설정이다. */
    public ModelSetting(
        List<Stop> tiers, ModelTier defaultTier, HiddenModels hidden, String sharedName, Map<String, PersonalCategory> personal) {
        this(tiers, defaultTier, null, hidden, sharedName, personal);
    }


    /** 줄이 없을 때의 설정이다. 모든 칸이 비었다. */
    public static ModelSetting empty() {
        return new ModelSetting(emptyTiers(), null, HiddenModels.none());
    }


    /** 빈 칸 다섯이다. */
    public static List<Stop> emptyTiers() {
        return Arrays.stream(ModelTier.values()).map(Stop::empty).toList();
    }


    public Stop stop(ModelTier tier) {
        return tiers.get(tier.ordinal());
    }


    /**
     * 고른 적이 없는 사용자가 지금 도는 그룹 기본 범주와 단계다. 저장된 범주를 껐거나 그 범주의 그 단계가 비었으면 공용 범주다. 저장된
     * 값은 그대로라 다시 켜면 그 범주로 돌아온다.
     */
    public CategoryChoice groupDefault() {
        boolean usable = defaultCategory != null && selectable(new CategoryChoice(defaultCategory, defaultTier));
        return new CategoryChoice(usable ? defaultCategory : null, defaultTier);
    }


    /** 그룹 기본으로 새로 고를 수 있는 쌍인가. 켜진 범주의 채운 단계여야 한다. */
    public boolean selectable(CategoryChoice choice) {
        if (choice.tier() == null) {
            return false;
        }
        if (choice.category() == null) {
            return !stop(choice.tier()).isEmpty();
        }
        PersonalCategory category = personal.get(choice.category());
        return category != null && category.enabled() && !category.tiers().get(choice.tier().ordinal()).isEmpty();
    }


    /** 저장할 그룹 기본 범주와 단계를 한 쌍으로 바꾼다. */
    public ModelSetting withGroupDefault(CategoryChoice next) {
        return new ModelSetting(tiers, next.tier(), next.category(), hidden, sharedName, personal);
    }


    public ModelSetting withTiers(List<Stop> nextTiers, ModelTier nextDefault) {
        return new ModelSetting(nextTiers, nextDefault, defaultCategory, hidden, sharedName, personal);
    }


    public ModelSetting withHidden(HiddenModels nextHidden) {
        return new ModelSetting(tiers, defaultTier, defaultCategory, nextHidden, sharedName, personal);
    }


    public ModelSetting withSharedName(String nextName) {
        return new ModelSetting(tiers, defaultTier, defaultCategory, hidden, nextName, personal);
    }


    /** 그 선언의 범주를 바꾼다. null 이면 범주를 뺀다. */
    public ModelSetting withPersonal(String id, PersonalCategory category) {
        Map<String, PersonalCategory> next = new LinkedHashMap<>(personal);
        if (category == null) {
            next.remove(id);
        } else {
            next.put(id, category);
        }
        return new ModelSetting(tiers, defaultTier, defaultCategory, hidden, sharedName, next);
    }
}
