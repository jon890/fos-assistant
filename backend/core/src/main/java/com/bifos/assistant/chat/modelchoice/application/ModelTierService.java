package com.bifos.assistant.chat.modelchoice.application;

import com.bifos.assistant.chat.modelchoice.application.dto.CategoryChoice;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryListing;
import com.bifos.assistant.chat.modelchoice.application.dto.CategoryUse;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelOptions;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelSetting;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelTierOptions;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ModelSelectionMode;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.InternalValuePolicy;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 그룹 단계와 사용자 기본값을 해석한다.
 *
 * <p>칸은 ChatGPT 의 Thinking 슬라이더 다섯 칸이다(ADR-20261101 / model-setting). 칸 정의는 그룹 설정 줄
 * ({@link ModelSettingStore})에서 읽는다. 에이전트는 모델을 갖지 않으므로 모든 에이전트가 같은 칸을 따른다. 고르지 않은
 * 대화는 사용자 기본, 그룹 기본 차례로 범주와 칸을 정하고({@link #startingChoice}), 둘 다 없거나 고른 칸이 비었으면 개인 구독 범주와 같은 기본 단계
 * ({@link ModelCategoryChoices#defaultTierOf})로 돈다. 칸이 모두 비었으면 profile 의 기본 모델을 적어 보내고, 그것도 없으면 보내지 않고
 * 거절한다. 모델을 비운 채로는 보내지 않는다. 대화 없이 도는 실행({@link #detachedChoice})도 같은 차례다. 이 차례는 고르지 않은 실행의
 * 기본값일 뿐이고, 실패한 실행을 다른 단계나 provider 로 넘기지 않는다.
 *
 * <p>실행할 때는 단계가 가리키는 모델이 Hermes 목록에 없다는 이유만으로 막지 않는다. Hermes 가 돌려준 목록이
 * 대체 목록일 수 있고(최근 모델이 빠진다), 정말 못 쓰는 모델이면 Hermes 가 그 실행을 거절해 실행 기록에 남는다.
 * 목록에 없으면 캐시를 건너뛰고 한 번 다시 읽어 보고, 그래도 없으면 경고만 남기고 그 값으로 보낸다. 단계를 고르는
 * 입력 검증({@link #resolveTier})은 다시 읽은 뒤에도 없으면 거절한다.
 *
 * <p>실행 직전의 숨김 판정은 이렇게 채운 모델에도 적용한다.
 *
 * <p>범주는 실행 종류로 정한다(Claude 구독 설계 DECISION15). 사용자가 보낸 turn({@link #resolve})은 대화의 범주를 읽는다. 사람 없는
 * 실행({@link #resolveAutomatic}, {@link #ownerDetachedChoice})은 그 사용자의 기본 범주, 고른 적이 없으면 그룹 기본 범주를 읽고, 그
 * 범주를 쓸 수 없으면 공용 범주다(2026-12-20, 2026-12-25 사용자 결정). 맡긴 실행({@link #resolveDelegated})은 부모의 범주를 따르고 그 에이전트에서 쓸 수 없으면 공용 범주다.
 * 판단 실행({@link #judgeChoice})은 원래 실행의 범주와 판단 단계를 따른다. 품질 평가의 채점({@link #ownerDetachedChoice})은 평가 계정이 고른 범주이고,
 * 고르지 않았으면 그룹 기본을 따르지 않고 공용 범주다.
 *
 * <p>평가가 모델을 고정한 대화({@link EvaluationModelPins})는 실행 종류와 상관없이 그 모델로 돈다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ModelTierService {

    private final ModelSettingStore settings;
    private final AppUserRepository users;
    private final ModelOptionsService modelOptions;
    private final ModelVisibilityService visibility;
    private final GroupModelCatalogService groupCatalog;
    private final ModelCategoryAvailability availability;
    private final ModelCategoryChoices categoryChoices;
    private final Clock clock;
    private final SharedModelPolicy sharedPolicy;
    private final EvaluationModelPins pins;


    /**
     * 요청자가 고를 수 있는 단계와 기본값이다.
     *
     * <p>단계가 가리키는 모델과 effort 는 역할과 상관없이 준다. 단계를 고르는 곳이 모든 사용자에게 그 값을 보인다
     * (ADR-20261119 / tier-model-names). provider 는 화면이 그리지 않는 내부 값이라 {@code ADMIN} 역할에게만 준다
     * (ADR-063). 빈 칸은 고를 수 없어 내지 않는다. ChatGPT 가 요금제마다 칸 수를 달리 보이는 것과 같다.
     */
    @Transactional(readOnly = true)
    public ModelTierOptions optionsFor(CurrentUser user, Agent agent) {
        return optionsFor(user, agent, null);
    }


    /**
     * 그 대화에서 고를 수 있는 범주와 지금 도는 범주를 더한다. 대화가 아직 없으면 null 이고 {@link #startingChoice} 의 범주에서 시작한다. 오늘
     * 공용 사용량은 {@link SharedQuotaReader} 가 채운다.
     */
    @Transactional(readOnly = true)
    public ModelTierOptions optionsFor(CurrentUser user, Agent agent, Conversation conversation) {
        ModelSetting setting = settings.read(user.groupId());
        List<ModelSetting.Stop> filled = setting.tiers().stream()
            .filter(stop -> !stop.isEmpty())
            .toList();
        boolean internal = InternalValuePolicy.visibleTo(user);
        String defaultProvider = internal && filled.stream().anyMatch(stop -> stop.provider() == null)
            ? modelOptions.optionsForAgent(user.groupId(), agent).defaultProvider()
            : null;
        List<ModelTierOptions.Tier> sharedTiers = filled.stream()
            .map(stop -> internal ? ModelCategoryChoices.view(stop, defaultProvider) : ModelCategoryChoices.withoutProvider(stop))
            .toList();
        CategoryChoice userDefault = userDefaultOf(user);
        String starting = startingChoice(user, setting).category();
        CategoryListing listing = categoryChoices.listing(user, agent, setting, conversation, starting, sharedTiers, internal);
        return new ModelTierOptions(
            sharedTiers,
            userDefault.tier(),
            setting.defaultTier(),
            user.isAdmin(),
            listing.categories(),
            listing.selected(),
            null);
    }


    /**
     * 범주와 칸을 고르지 않은 대화와 사람 없는 실행이 시작하는 쌍이다. 사용자가 고른 기본이 먼저고, 한 번도 고르지 않았으면 그룹 기본이다.
     * 사용자가 공용 범주를 골랐으면 칸만 저장돼 있으므로 그룹 기본 범주로 바꾸지 않는다. 고른 범주에 칸이 없으면 그룹 기본 칸을 채운다.
     *
     * <p>품질 평가 계정은 그룹 기본 범주를 따르지 않는다. 묶음 평가와 모델을 정하지 않은 배포 뒤 확인은 공용 범주다(Claude 구독 스펙 REQ18).
     */
    @Transactional(readOnly = true)
    public CategoryChoice startingChoice(CurrentUser user) {
        return startingChoice(user, settings.read(user.groupId()));
    }


    private CategoryChoice startingChoice(CurrentUser user, ModelSetting setting) {
        CategoryChoice own = userDefaultOf(user);
        if (own.tier() != null) {
            return own;
        }
        boolean followsGroup = own.category() == null && !users.findById(user.id()).map(AppUser::evaluation).orElse(false);
        return followsGroup ? setting.groupDefault() : new CategoryChoice(own.category(), setting.defaultTier());
    }


    /**
     * 요청자의 기본 범주와 칸을 한 쌍으로 바꾼다. 대화에서 칸이나 범주를 고를 때 같은 트랜잭션에서 불린다. 따로 정하는 설정 창은 없다.
     *
     * <p>모두 빈 공용 범주로 바꾸면 고른 칸이 없다. 그대로 두 값을 비우면 고른 적 없는 사용자와 구별되지 않아 다음 실행이 그룹 기본 범주로
     * 돌아가므로, 그룹 기본 칸(없으면 첫 칸)의 이름을 남긴다. 그 칸이 비어 있어 도는 모델은 바뀌지 않는다(Claude 구독 스펙 DECISION38).
     */
    @Transactional
    public void saveUserDefault(CurrentUser user, CategoryChoice choice) {
        ModelTier tier = choice.tier() != null ? choice.tier() : settings.read(user.groupId()).defaultTier();
        String stored = (tier != null ? tier : ModelTier.INSTANT).name();
        if (users.updateModelDefault(user.id(), stored, choice.category(), clock.instant().truncatedTo(ChronoUnit.MICROS)) == 0
            && !users.existsById(user.id())) {
            throw new ApiException(ErrorCode.FORBIDDEN, "the signed-in user does not exist");
        }
    }


    /**
     * 그룹의 칸 다섯과 그룹 기본 칸을 저장한다.
     *
     * <p>저장된 값과 provider 나 모델이 다른 칸만 그룹 목록({@link GroupModelCatalogService})과 견준다. 들고 있던
     * 목록에 없으면 다시 읽어 보고, 그래도 없으면 {@code VALIDATION_FAILED} 다. 바뀌지 않은 칸은 견주지 않아, 목록을
     * 읽지 못해도 effort 만 고치거나 칸을 비우는 저장은 된다. 바뀐 칸은 provider 를 비울 수 없다. 옮겨 온 정의의 빈
     * provider 는 바꾸지 않으면 그대로 둔다.
     *
     * <p>검증은 트랜잭션 밖에서 끝낸다. 목록 조회가 Hermes 를 부를 수 있어 DB 연결을 쥔 채 기다리지 않게 한다.
     *
     * @throws ApiException {@code VALIDATION_FAILED}. 칸이 다섯 개가 아니거나 값이 맞지 않거나 목록에 없을 때.
     * {@code MODEL_HIDDEN}. 바뀐 칸이 그룹이 숨긴 모델일 때. 바뀐 칸이 있는데 목록을 읽지 못하면 그 오류가 그대로 나간다
     */
    public void saveGroup(CurrentUser user, List<ModelTierOptions.Tier> tiers, ModelTier defaultTier) {
        settings.saveTiers(user.groupId(), validatedTiers(user, tiers), defaultTier);
    }


    /**
     * {@link #saveGroup} 의 검사를 하고 저장할 칸 다섯을 차례대로 돌려준다. 저장은 부르는 쪽이 한다.
     *
     * @throws ApiException {@link #saveGroup} 과 같다
     */
    public List<ModelSetting.Stop> validatedTiers(CurrentUser user, List<ModelTierOptions.Tier> tiers) {
        if (!user.isAdmin()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "this action is limited to the group admin");
        }
        if (tiers == null || tiers.stream().anyMatch(tier -> tier == null || tier.tier() == null)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "all model tiers must be supplied exactly once");
        }
        List<ModelTierOptions.Tier> normalizedTiers = tiers.stream().map(TierMappingRules::normalize).toList();
        if (normalizedTiers.size() != ModelTier.values().length
            || normalizedTiers.stream()
                .map(ModelTierOptions.Tier::tier)
                .distinct()
                .count() != ModelTier.values().length) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "all model tiers must be supplied exactly once");
        }
        for (ModelTierOptions.Tier tier : normalizedTiers) {
            if (!TierMappingRules.isValidMapping(tier)) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "invalid model tier definition");
            }
        }
        ModelSetting stored = settings.read(user.groupId());
        List<ModelTierOptions.Tier> changed = normalizedTiers.stream()
            .filter(tier -> !TierMappingRules.isFallback(tier))
            .filter(tier -> {
                ModelSetting.Stop before = stored.stop(tier.tier());
                return !Objects.equals(tier.provider(), before.provider()) || !Objects.equals(tier.model(), before.model());
            })
            .toList();
        for (ModelTierOptions.Tier tier : changed) {
            if (tier.provider() == null) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "a changed model tier must name its provider");
            }
            visibility.requireVisible(user.groupId(), ModelChoice.stored(tier.provider(), tier.model(), null));
        }
        requireOffered(user.groupId(), changed);
        return normalizedTiers.stream()
            .sorted(Comparator.comparing(ModelTierOptions.Tier::tier))
            .map(tier -> new ModelSetting.Stop(tier.tier(), tier.provider(), tier.model(), tier.reasoningEffort()))
            .toList();
    }


    /** 바뀐 칸이 모두 그룹 목록에 있는지 본다. 들고 있던 목록에 없으면 한 번 다시 읽는다. */
    private void requireOffered(Long groupId, List<ModelTierOptions.Tier> changed) {
        if (changed.isEmpty()) {
            return;
        }
        List<ModelTierOptions.Tier> missing = groupCatalog.catalogFor(groupId).missing(changed);
        if (missing.isEmpty()) {
            return;
        }
        log.warn("바뀐 칸의 모델이 그룹 목록에 없어 다시 읽는다 tiers={}", missing.stream().map(ModelTierOptions.Tier::tier).toList());
        missing = groupCatalog.refreshedCatalogFor(groupId).missing(missing);
        if (!missing.isEmpty()) {
            log.warn("다시 읽어도 바뀐 칸의 모델이 그룹 목록에 없어 저장을 거절한다 tiers={}", missing.stream().map(ModelTierOptions.Tier::tier).toList());
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "the selected model is not in the group model catalog");
        }
    }


    /**
     * 사용자가 보낸 turn 이 Hermes 에 보낼 값을 정한다. 대화의 범주와 단계, 사용자 기본, 그룹 기본 차례다(Claude 구독 스펙 REQ5).
     *
     * <p>개인 구독 범주를 쓸 수 없을 때는 설계 「범주를 쓸 수 있는 조건」 의 표대로 한다. 대화가 고른 범주의 토큰이 없으면
     * {@code MODEL_CATEGORY_UNAVAILABLE}, 선언을 한 번도 읽지 못했으면 {@code MODEL_PROVIDER_UNREADABLE} 이고, 그 밖은 공용 범주로
     * 돈다. 공용 범주에서 정한 모델이 그룹이 숨긴 것이면 다른 모델로 바꾸지 않고 {@code MODEL_HIDDEN} 으로 거절하고, 보낼 모델을
     * 정하지 못했으면 {@code MODEL_NOT_CONFIGURED} 로 거절한다.
     */
    @Transactional(readOnly = true)
    public ResolvedModelTier resolve(CurrentUser user, Conversation conversation, Agent agent) {
        ResolvedModelTier pinned = pinned(user, conversation, agent);
        if (pinned != null) {
            return pinned;
        }
        CategoryChoice running = turnChoice(user, conversation, agent);
        return running.category() == null
            ? shared(user, agent, running.tier())
            : personal(settings.read(user.groupId()), running);
    }


    /**
     * 사용자가 보낸 turn 이 도는 범주와 고른 단계다. 쓸 수 없는 범주는 {@link #resolve} 와 같이 공용 범주로 바꾸거나 거절한다. 단계는 고른 값 그대로라 그 칸이
     * 비었거나 null 일 수 있다.
     */
    @Transactional(readOnly = true)
    public CategoryChoice turnChoice(CurrentUser user, Conversation conversation, Agent agent) {
        boolean chosen = conversation.modelSelectionMode() == ModelSelectionMode.TIER;
        CategoryChoice selected = selectedChoice(user, conversation);
        if (selected.category() != null) {
            ModelSetting setting = settings.read(user.groupId());
            CategoryUse use = availability.judge(user, agent, setting, selected.category());
            if (use == CategoryUse.USABLE || (chosen && use == CategoryUse.NOT_AUTHENTICATED)) {
                return selected;
            }
            if (chosen && use == CategoryUse.UNREADABLE) {
                throw new ApiException(ErrorCode.MODEL_PROVIDER_UNREADABLE, "the model provider declarations are unreadable");
            }
            if (chosen && use == CategoryUse.NO_CREDENTIAL) {
                throw new ApiException(ErrorCode.MODEL_CATEGORY_UNAVAILABLE, "the selected model category has no credential");
            }
        }
        return new CategoryChoice(null, selected.tier());
    }


    /** 대화가 고른 범주와 단계다. 고른 적이 없으면 {@link #startingChoice} 다. 그 범주를 쓸 수 있는지는 보지 않는다. */
    @Transactional(readOnly = true)
    public CategoryChoice selectedChoice(CurrentUser user, Conversation conversation) {
        return conversation.modelSelectionMode() == ModelSelectionMode.TIER
            ? new CategoryChoice(conversation.modelCategory(), conversation.modelTier())
            : startingChoice(user);
    }


    /** {@link #resolveAutomatic} 이 도는 범주와 고른 단계다. */
    @Transactional(readOnly = true)
    public CategoryChoice automaticChoice(CurrentUser user, Conversation conversation, Agent agent, ModelTier tier) {
        return ownDefault(user, agent, tier)
            .map(own -> new CategoryChoice(own.category(), own.tier()))
            .orElseGet(() -> new CategoryChoice(null, tier != null ? tier : tierOf(user, conversation)));
    }


    /**
     * 사람 없는 실행(예약 작업, 아침 브리핑, 먼저 살펴보기, 하루 정리, 비서 제안)과 대화 밖 요약이 돌 값이다. 그 사용자의 기본 범주와
     * 단계로 돌고, 고른 적이 없으면 그룹 기본으로 돈다. 대화의 선택은 읽지 않는다. 기본 범주가 없거나 지금 쓸 수 없으면 {@link #resolveShared} 다(Claude 구독 스펙 DECISION28).
     * 예약 작업의 단계({@code tier})가 있으면 그 단계를 쓰고 대화의 선택은 바꾸지 않는다(single-chat-ui 설계 DECISION27).
     */
    @Transactional(readOnly = true)
    public ResolvedModelTier resolveAutomatic(CurrentUser user, Conversation conversation, Agent agent, ModelTier tier) {
        ResolvedModelTier pinned = pinned(user, conversation, agent);
        if (pinned != null) {
            return pinned;
        }
        return ownDefault(user, agent, tier).orElseGet(() -> resolveShared(user, conversation, agent, tier));
    }


    /**
     * 공용 범주로 돌 값이다. 부모가 공용 범주로 돈 맡긴 실행은 부모의 단계를 {@code tier} 로 넘긴다. 단계는 {@code tier}, 대화의 단계, 사용자 기본 단계, 그룹 기본
     * 단계 차례다.
     */
    @Transactional(readOnly = true)
    public ResolvedModelTier resolveShared(CurrentUser user, Conversation conversation, Agent agent, ModelTier tier) {
        ResolvedModelTier pinned = pinned(user, conversation, agent);
        if (pinned != null) {
            return pinned;
        }
        return shared(user, agent, tier != null ? tier : tierOf(user, conversation));
    }


    /**
     * 맡긴 실행이 돌 값이다. 부모의 범주와 단계를 따르고 맡은 에이전트에서 그 범주를 쓸 수 없으면 공용 범주의 같은 단계다(스펙 REQ18).
     * {@code parent} 가 null 이면 {@link #selectedChoice} 를 따른다. 맡기며 고른 단계는 {@link DelegatedModelTiers} 가 확인한 뒤 부모의 범주와 함께 넘긴다.
     */
    @Transactional(readOnly = true)
    public ResolvedModelTier resolveDelegated(CurrentUser user, Conversation conversation, Agent agent, CategoryChoice parent) {
        ResolvedModelTier pinned = pinned(user, conversation, agent);
        if (pinned != null) {
            return pinned;
        }
        CategoryChoice inherited = parent != null ? parent : selectedChoice(user, conversation);
        if (inherited.category() != null) {
            ModelSetting setting = settings.read(user.groupId());
            if (availability.judge(user, agent, setting, inherited.category()) == CategoryUse.USABLE) {
                return personal(setting, inherited);
            }
        }
        return resolveShared(user, conversation, agent, inherited.tier());
    }


    /**
     * 자기 구독으로 시작한 일을 이을 값이다. {@link #turnChoice} 와 달리 그 범주를 쓸 수 없으면 공용으로 바꾸지 않는다. 거절된 토큰은 보내 보고 토큰 안내를 보인다.
     *
     * @throws ApiException 선언을 읽지 못했으면 {@code MODEL_PROVIDER_UNREADABLE}, 그 밖에 쓸 수 없으면 {@code MODEL_CATEGORY_UNAVAILABLE}
     */
    @Transactional(readOnly = true)
    public ResolvedModelTier resolveFollowed(CurrentUser user, Agent agent, CategoryChoice followed) {
        ModelSetting setting = settings.read(user.groupId());
        return switch (availability.judge(user, agent, setting, followed.category())) {
            case USABLE, NOT_AUTHENTICATED -> personal(setting, followed);
            case UNREADABLE -> throw new ApiException(ErrorCode.MODEL_PROVIDER_UNREADABLE, "the model provider declarations are unreadable");
            case NO_CREDENTIAL, NOT_OFFERED -> throw new ApiException(
                ErrorCode.MODEL_CATEGORY_UNAVAILABLE, "the subscription of the followed run cannot be used anymore");
        };
    }


    /** 원래 실행의 provider 에 해당하는 범주에서 판단 단계를 고른다. 쓸 수 없거나 칸이 비었으면 공용으로 돈다. */
    @Transactional(readOnly = true)
    public ResolvedModelTier judgeChoice(CurrentUser user, Agent agent, String originProvider, ModelTier tier) {
        String category = availability.categoryOfProvider(originProvider).orElse(null);
        if (category != null && tier != null) {
            ModelSetting setting = settings.read(user.groupId());
            if (availability.judge(user, agent, setting, category) == CategoryUse.USABLE
                && !setting.personal().get(category).tiers().get(tier.ordinal()).isEmpty()) {
                return personal(setting, new CategoryChoice(category, tier));
            }
        }
        return detachedChoice(user, agent, tier);
    }


    /**
     * 대화 없이 사용자 한 사람의 일을 하는 실행(추천 질문, 품질 평가 채점)이 보낼 값이다. 그 사용자의 기본 범주(고른 적이 없으면 그룹 기본 범주)를 쓸 수 있으면 그 범주이고, 아니면
     * {@link #detachedChoice} 다.
     */
    @Transactional(readOnly = true)
    public ResolvedModelTier ownerDetachedChoice(CurrentUser user, Agent agent) {
        return ownDefault(user, agent, null).orElseGet(() -> detachedChoice(user, agent));
    }


    /** {@link #ownerDetachedChoice(CurrentUser, Agent)} 와 같되 단계를 정해 둔 실행이다. 예약 작업이 시킨 쓰기를 읽는 판단이 쓴다. */
    @Transactional(readOnly = true)
    public ResolvedModelTier ownerDetachedChoice(CurrentUser user, Agent agent, ModelTier tier) {
        return ownDefault(user, agent, tier).orElseGet(() -> detachedChoice(user, agent, tier));
    }


    /**
     * 대화 없이 도는 실행이 공용 범주로 돌 때 보낼 값이다. 사용자 기본 칸, 그룹 기본 칸 차례로 정하고 둘 다 없거나 그 칸이 비었으면
     * 채운 칸으로 돈다.
     *
     * <p>숨김은 판정하지 않는다. 실행 줄을 먼저 만든 뒤 {@link #requireRunnable(CurrentUser, Agent, ModelChoice)} 로
     * 판정해야 거절해도 그 오류 코드로 실패한 줄이 남는다. 숨긴 모델을 가리키는 칸이면 그 값을 그대로 돌려준다.
     */
    @Transactional(readOnly = true)
    public ResolvedModelTier detachedChoice(CurrentUser user, Agent agent) {
        return resolveTier(user, defaultTierOf(user), agent, false, true);
    }


    /**
     * 대화 없는 실행이 정해 둔 칸이다. 그 칸의 정의가 비었으면 {@link #detachedChoice} 의 차례로 간다. 숨김은 {@link #detachedChoice} 처럼 판정하지 않는다.
     * 판단 실행이 공용 범주로 돌 때 쓴다.
     */
    @Transactional(readOnly = true)
    public ResolvedModelTier detachedChoice(CurrentUser user, Agent agent, ModelTier tier) {
        if (tier == null || settings.read(user.groupId()).stop(tier).isEmpty()) {
            return detachedChoice(user, agent);
        }
        return resolveTier(user, tier, agent, false, true);
    }


    /**
     * 보내려는 값이 그룹이 숨긴 모델이면 {@code MODEL_HIDDEN}, 보낼 모델을 정하지 못했으면 {@code MODEL_NOT_CONFIGURED} 로 거절한다.
     *
     * <p>실행 줄을 먼저 만든 뒤 판정하는 실행이 쓴다. 판정하는 값과 실행 줄에 적고 보내는 값이 같은 것이어야
     * 하므로 값을 인자로 받는다.
     */
    @Transactional(readOnly = true)
    public void requireRunnable(CurrentUser user, Agent agent, ModelChoice choice) {
        sharedPolicy.requireRunnable(user.groupId(), agent, choice);
    }


    /** 평가가 모델을 고정한 대화면 그 모델이다. 단계와 범주는 없고 숨긴 모델이면 거절한다. 고정하지 않았으면 null 이다. */
    private ResolvedModelTier pinned(CurrentUser user, Conversation conversation, Agent agent) {
        ModelChoice choice = conversation == null ? null : pins.find(conversation.id()).orElse(null);
        if (choice == null) {
            return null;
        }
        sharedPolicy.requireRunnable(user.groupId(), agent, choice);
        return new ResolvedModelTier(choice, null);
    }


    /** 공용 범주의 단계로 돌 값이다. 단계가 없거나 그 칸이 비었으면 채운 칸으로 돈다. 숨긴 모델이거나 채울 값이 없으면 거절한다. */
    private ResolvedModelTier shared(CurrentUser user, Agent agent, ModelTier tier) {
        ResolvedModelTier resolved = resolveTier(user, tier, agent, false, false);
        sharedPolicy.requireRunnable(user.groupId(), agent, resolved.choice());
        return resolved;
    }


    /**
     * 사용자 기본 범주, 고른 적이 없으면 그룹 기본 범주로 돌 값이다. 판단 실행과 같이 그 범주를 지금 쓸 수 있고 단계 칸이 채워져 있을 때만 준다. 기본 범주가 없거나
     * 토큰이 거절됐거나 만료됐으면(다시 넣기 전까지 늘 실패한다) 비어 있다. 단계는 {@code tier}, 사용자 기본 단계, 그룹 기본 단계 차례다.
     */
    private Optional<ResolvedModelTier> ownDefault(CurrentUser user, Agent agent, ModelTier tier) {
        ModelSetting setting = settings.read(user.groupId());
        CategoryChoice own = startingChoice(user, setting);
        if (own.category() == null) {
            return Optional.empty();
        }
        ModelTier selected = tier != null ? tier : own.tier();
        if (availability.judge(user, agent, setting, own.category()) != CategoryUse.USABLE
            || availability.rejectedOrExpired(user, own.category())
            || selected != null && setting.personal().get(own.category()).tiers().get(selected.ordinal()).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(personal(setting, new CategoryChoice(own.category(), selected)));
    }


    /** 개인 구독 범주의 단계로 돌 값이다. 판정이 쓸 수 있다고 본 범주만 부르므로 선언이 있다. */
    private ResolvedModelTier personal(ModelSetting setting, CategoryChoice selected) {
        ModelProviderDeclaration declaration = availability.declaration(selected.category())
            .orElseThrow(() -> new ApiException(ErrorCode.MODEL_PROVIDER_UNREADABLE, "the model provider declaration is missing"));
        return ModelCategoryChoices.personal(setting, declaration, selected.tier());
    }


    /** 대화에 적힌 단계, 없으면 사용자 기본 단계와 그룹 기본 단계 차례다. 범주는 보지 않는다. */
    private ModelTier tierOf(CurrentUser user, Conversation conversation) {
        return conversation != null && conversation.modelSelectionMode() == ModelSelectionMode.TIER
            ? conversation.modelTier()
            : defaultTierOf(user);
    }


    /** 사용자 기본 범주와 단계다. 저장된 값 그대로라 단계가 null 일 수 있다. */
    private CategoryChoice userDefaultOf(CurrentUser user) {
        return users.findById(user.id())
            .map(it -> new CategoryChoice(it.modelDefaultCategory(), tierOf(it.modelDefaultTier())))
            .orElse(new CategoryChoice(null, null));
    }


    /** 고르지 않은 실행의 칸이다. 사용자 기본 칸이 먼저고 없으면 그룹 기본 칸이다. 둘 다 없으면 null 이다. */
    private ModelTier defaultTierOf(CurrentUser user) {
        ModelTier own = users.findById(user.id())
            .map(it -> tierOf(it.modelDefaultTier()))
            .orElse(null);
        return own != null ? own : settings.read(user.groupId()).defaultTier();
    }


    /**
     * 단계를 고르는 입력을 검증하며 실제 요청 값을 만든다. mapping 이 빈 단계는 채운 단계의 값으로 돈다.
     *
     * <p>단계가 가리키는 모델이 목록에 없으면 목록을 다시 읽고, 그래도 없으면 {@code VALIDATION_FAILED} 이다.
     */
    @Transactional(readOnly = true)
    public ResolvedModelTier resolveTier(CurrentUser user, ModelTier tier, Agent agent) {
        if (tier == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "unknown model tier");
        }
        return resolveTier(user, tier, agent, true, false);
    }


    /**
     * @param selected 고른 칸. null 이거나 비었으면 채운 기본 칸으로 돈다. 돌려주는 단계는 실제로 돌 칸이다
     * @param strict 참이면 다시 읽은 뒤에도 목록에 없는 모델을 거절한다. 거짓이면(실행) 경고만 남기고 보낸다
     * @param deferHidden 참이면 숨긴 모델을 거절하지 않고 그 값을 돌려준다. 호출한 쪽이 실행 줄을 만든 뒤 판정한다
     */
    private ResolvedModelTier resolveTier(
        CurrentUser user, ModelTier selected, Agent agent, boolean strict, boolean deferHidden) {
        ModelSetting setting = settings.read(user.groupId());
        ModelTier tier = selected != null && !setting.stop(selected).isEmpty()
            ? selected
            : ModelCategoryChoices.defaultTierOf(setting.tiers(), setting.defaultTier());
        if (tier == null) {
            ModelChoice fallback = sharedPolicy.profileDefault(agent);
            if (!deferHidden) {
                sharedPolicy.requireRunnable(user.groupId(), agent, fallback);
            }
            return new ResolvedModelTier(fallback, null);
        }
        ModelSetting.Stop definition = setting.stop(tier);
        ModelOptions options = modelOptions.optionsForAgent(user.groupId(), agent);
        String provider = definition.provider();
        if (provider == null) {
            provider = options.defaultProvider();
        }
        if (provider == null) {
            // provider 를 비운 옛 정의다. profile 에도 기본 provider 가 없으면 어디로 보낼지 정할 수 없어 다른 칸으로 넘기지 않고 거절한다
            if (!deferHidden) {
                sharedPolicy.requireRunnable(user.groupId(), agent, ModelChoice.defaults());
            }
            return new ResolvedModelTier(ModelChoice.defaults(), tier);
        }
        ModelChoice choice = ModelChoice.of(provider, definition.model(), definition.reasoningEffort());
        if (deferHidden) {
            if (visibility.hiddenFor(user.groupId()).hides(choice.provider(), choice.model())) {
                return new ResolvedModelTier(choice, tier);
            }
        } else {
            visibility.requireVisible(user.groupId(), choice);
        }
        if (!options.offers(choice.provider(), choice.model())) {
            log.warn(
                "단계 모델이 들고 있던 목록에 없어 다시 읽는다 profile={} tier={} provider={} model={} providerModels={}",
                agent.hermesProfile(),
                tier,
                choice.provider(),
                choice.model(),
                providerModelCount(options, choice.provider()));
            options = modelOptions.refreshedOptionsForAgent(user.groupId(), agent);
            if (!options.offers(choice.provider(), choice.model())) {
                log.warn(
                    "다시 읽어도 단계 모델이 목록에 없다 {} profile={} tier={} provider={} model={} providerModels={}",
                    strict ? "입력을 거절한다" : "그대로 보낸다",
                    agent.hermesProfile(),
                    tier,
                    choice.provider(),
                    choice.model(),
                    providerModelCount(options, choice.provider()));
                if (strict) {
                    throw new ApiException(
                        ErrorCode.VALIDATION_FAILED, "the selected model is unavailable for this agent");
                }
            }
        }
        return new ResolvedModelTier(choice, tier);
    }


    /** 목록에서 그 provider 가 가진 모델 수다. 없는 provider 는 0 이다. */
    private static int providerModelCount(ModelOptions options, String provider) {
        return options.providers().stream()
            .filter(row -> row.slug().equals(provider))
            .mapToInt(row -> row.models().size())
            .sum();
    }


    /** 단계의 화면 이름이다. ChatGPT 의 이름을 그대로 쓴다. */
    public static String labelOf(ModelTier tier) {
        return switch (tier) {
            case INSTANT -> "Instant";
            case MEDIUM -> "Medium";
            case HIGH -> "High";
            case EXTRA_HIGH -> "Extra High";
            case PRO -> "Pro";
        };
    }


    private static ModelTier tierOf(String value) {
        if (value == null) {
            return null;
        }
        try {
            return ModelTier.valueOf(value);
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "unknown stored model tier");
        }
    }
}
