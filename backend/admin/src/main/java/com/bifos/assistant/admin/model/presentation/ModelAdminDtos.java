package com.bifos.assistant.admin.model.presentation;

import com.bifos.assistant.admin.model.application.dto.AddedModelChange;
import com.bifos.assistant.admin.model.application.dto.PersonalCategoryInput;
import com.bifos.assistant.chat.modelchoice.application.dto.CatalogRefresh;
import com.bifos.assistant.chat.modelchoice.application.dto.GroupModelCatalog;
import com.bifos.assistant.chat.modelchoice.application.dto.HiddenModels;
import com.bifos.assistant.chat.modelchoice.application.dto.ModelTierOptions;
import com.bifos.assistant.hermes.application.dto.HermesModelCatalog;
import com.bifos.assistant.hermes.application.dto.ReasoningCapability;
import com.bifos.assistant.model.domain.type.ModelTier;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 관리자 모델 설정 경로가 주고받는 모양이다. 사용자 경로와 계약이 따로 바뀔 수 있어 겹치는 record 는 {@code ChatDtos} 에서 복사해 둔다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ModelAdminDtos {

    /**
     * 그룹 하나의 모델 목록이다. 단계별 모델을 고르는 목록과 숨길 모델을 고르는 후보가 같은 모양을 쓴다.
     *
     * @param catalog 단계별 모델이면 켜진 모든 에이전트에서 도는 provider 와 모델이고, 숨길 후보면 어느 profile 에든 있는
     * provider 와 모델이다. 목록을 읽지 못했으면 null 이다
     */
    public record GroupModelCatalogView(CatalogView catalog) {

        /** {@code unpriced} 는 provider 와 모델 이름들을 받아 가격을 모르는 모델을 낸다. 가격표를 읽지 못했으면 빈 값이다. */
        static GroupModelCatalogView from(GroupModelCatalog catalog, BiFunction<String, List<String>, Optional<List<String>>> unpriced) {
            return new GroupModelCatalogView(new CatalogView(
                catalog.providers().stream().map(provider -> ProviderView.from(provider, unpriced)).toList(),
                catalog.reasoningEfforts(), catalog.diagnostics()));
        }


        static GroupModelCatalogView missing() {
            return new GroupModelCatalogView(null);
        }
    }

    /**
     * 모델 목록을 다시 읽은 결과다. 목록은 담지 않는다. 화면이 목록 조회를 다시 부른다.
     *
     * @param status {@code REFRESHED}, {@code REUSED}, {@code FAILED} 가운데 하나
     * @param refreshedAt 켜진 profile 모두가 다시 읽기에 성공한 가장 이른 시각. 성공한 적 없는 profile 이 있으면 null 이다
     */
    public record CatalogRefreshView(String status, Instant refreshedAt) {

        static CatalogRefreshView from(CatalogRefresh refresh) {
            return new CatalogRefreshView(refresh.status().name(), refresh.refreshedAt());
        }
    }

    /** 그룹 목록의 provider 와 effort 선택지다. */
    public record CatalogView(
        List<ProviderView> providers, List<String> reasoningEfforts, GroupModelCatalog.Diagnostics diagnostics) {
    }

    /** 그룹의 숨김 목록 전체다. 저장할 때는 이 목록으로 통째로 바꾼다. */
    public record HiddenModelsView(@NotNull List<@NotNull @Valid HiddenModelEntry> entries) {

        static HiddenModelsView from(HiddenModels hidden) {
            return new HiddenModelsView(hidden.entries().stream()
                .map(entry -> new HiddenModelEntry(entry.provider(), entry.model()))
                .toList());
        }


        List<HiddenModels.Entry> toEntries() {
            return entries.stream()
                .map(entry -> new HiddenModels.Entry(entry.provider(), entry.model()))
                .toList();
        }
    }

    /**
     * 숨긴 provider 또는 모델 하나다.
     *
     * @param model null 이면 그 provider 전체다
     */
    public record HiddenModelEntry(@NotNull String provider, String model) {
    }

    /**
     * @param provider Hermes 가 부르는 provider 이름
     * @param name 화면에 보일 이름
     * @param models 그 provider 의 모델 이름
     * @param reasoning 모델 이름을 열쇠로 한 reasoning 지원과 끄기 지원. 모든 모델이 표에 있고, Hermes 가 밝히지 않은
     * 칸은 {@code UNKNOWN} 이다
     * @param unpricedModels {@code models} 가운데 가격을 몰라 하루 한도에서 0원으로 세는 모델. 가격표를 읽지 못해 판단할 수 없으면 null 이다
     */
    public record ProviderView(
        String provider,
        String name,
        List<String> models,
        Map<String, ReasoningCapability> reasoning,
        List<String> unpricedModels) {

        static ProviderView from(
            HermesModelCatalog.Provider provider, BiFunction<String, List<String>, Optional<List<String>>> unpriced) {
            Map<String, ReasoningCapability> reasoning = new LinkedHashMap<>();
            for (String model : provider.models()) {
                ReasoningCapability capability = provider.reasoning().getOrDefault(model, ReasoningCapability.UNKNOWN_ALL);
                reasoning.put(model, capability);
            }
            return new ProviderView(
                provider.slug(),
                provider.name(),
                provider.models(),
                Collections.unmodifiableMap(reasoning),
                unpriced.apply(provider.slug(), provider.models()).orElse(null));
        }
    }

    public record ModelTierDefinitionRequest(ModelTier tier, String provider, String model, String reasoningEffort) {

        ModelTierOptions.Tier toTier() {
            return new ModelTierOptions.Tier(tier, null, provider, model, reasoningEffort);
        }
    }

    /**
     * 그룹의 범주별 단계표 저장 요청이다.
     *
     * @param tiers 공용 범주의 칸 다섯
     * @param defaultCategory 그룹 기본 범주. {@code defaultTier} 와 한 쌍이고 null 이면 공용 범주다
     * @param sharedName 공용 범주 이름. null 이면 그대로 두고 빈 글이면 지운다
     * @param personal 선언 id 마다 개인 구독 범주. null 이면 모두 그대로 둔다
     */
    public record UpdateGroupModelTiersRequest(
        @NotNull List<@NotNull ModelTierDefinitionRequest> tiers,
        ModelTier defaultTier,
        @Size(max = 64) String defaultCategory,
        String sharedName,
        Map<String, @NotNull @Valid PersonalCategoryRequest> personal) {
    }

    /** 모델 이름 하나를 추가하거나 지우는 요청이다. */
    public record ChangeAddedModelRequest(@NotNull AddedModelChange change, @NotBlank String model) {
    }

    public record PersonalCategoryRequest(boolean enabled, @NotNull List<@NotNull ModelTierDefinitionRequest> tiers) {

        PersonalCategoryInput toInput() {
            return new PersonalCategoryInput(enabled, tiers.stream().map(ModelTierDefinitionRequest::toTier).toList());
        }
    }
}
