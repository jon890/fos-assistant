package com.bifos.assistant.chat.modelchoice.application.dto;

import com.bifos.assistant.hermes.application.dto.HermesModelCatalog;
import java.util.List;

/**
 * 그룹 하나의 모델 목록이다. 켜진 모든 에이전트의 profile 에서 도는 provider 와 모델만 담는다.
 *
 * @param providers 고를 수 있는 provider. 첫 profile 목록의 차례다. 각 provider 의 reasoning 표에는 모든 모델이 있고,
 * profile 마다 밝힌 지원이 다르면 {@code UNKNOWN} 이다
 * @param reasoningEfforts 고를 수 있는 effort. 낮은 것부터 적는다
 */
public record GroupModelCatalog(
    List<HermesModelCatalog.Provider> providers, List<String> reasoningEfforts, Diagnostics diagnostics) {

    public GroupModelCatalog(List<HermesModelCatalog.Provider> providers, List<String> reasoningEfforts) {
        this(providers, reasoningEfforts, null);
    }


    /** 목록에 이름이 있더라도 공용 단계 목록에서 빠지는 이유다. */
    public enum ExclusionReason {
        HIDDEN,
        PERSONAL_CATEGORY,
        NOT_IN_ALL_PROFILES
    }

    public record ExcludedModel(String provider, String model, ExclusionReason reason, int offeringProfiles) {
    }

    /** 인증 안 됨을 명시한 응답 수다. 실제 계정 권한을 뜻하지는 않는다. */
    public record UnauthenticatedProvider(String provider, int profileCount) {
    }

    /** 이름이나 자격 증명 없이 profile 수만 센다. 다시 읽기 응답도 실제 제공자 조회의 성공을 보장하지 않는다. */
    public record Diagnostics(
        int profileCount, int cacheReadProfiles, int refreshReplyProfiles, int staleProfiles,
        List<ExcludedModel> excludedModels, List<UnauthenticatedProvider> unauthenticatedProviders) {
    }


    /** 그 provider 의 그 모델이 목록에 있는가. */
    public boolean offers(String provider, String model) {
        return providers.stream()
            .anyMatch(row -> row.slug().equals(provider) && row.models().contains(model));
    }


    /** 그 칸들 가운데 목록에 없는 provider 와 모델을 가리키는 칸이다. 받은 차례다. */
    public List<ModelTierOptions.Tier> missing(List<ModelTierOptions.Tier> tiers) {
        return tiers.stream().filter(tier -> !offers(tier.provider(), tier.model())).toList();
    }
}
