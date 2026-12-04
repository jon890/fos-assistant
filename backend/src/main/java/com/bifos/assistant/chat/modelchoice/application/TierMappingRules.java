package com.bifos.assistant.chat.modelchoice.application;

import com.bifos.assistant.chat.modelchoice.application.dto.ModelTierOptions;
import com.bifos.assistant.model.domain.ModelChoice;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 관리자가 보낸 단계 정의 한 칸을 다듬고 형식을 본다. {@link ModelTierService#validatedTiers} 가 쓴다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class TierMappingRules {

    static ModelTierOptions.Tier normalize(ModelTierOptions.Tier tier) {
        return new ModelTierOptions.Tier(
            tier.tier(),
            tier.label(),
            blankToNull(tier.provider()),
            blankToNull(tier.model()),
            tier.reasoningEffort());
    }


    static boolean isValidMapping(ModelTierOptions.Tier tier) {
        if (tier == null || tier.tier() == null) {
            return false;
        }
        if (isFallback(tier)) {
            return true;
        }
        return tier.model() != null
            && tier.model().length() <= ModelChoice.MODEL_MAX_LENGTH
            && (tier.provider() == null || tier.provider().length() <= ModelChoice.PROVIDER_MAX_LENGTH)
            && tier.reasoningEffort() != null
            && ModelChoice.REASONING_EFFORTS.contains(tier.reasoningEffort());
    }


    static boolean isFallback(ModelTierOptions.Tier tier) {
        return tier.provider() == null && tier.model() == null && tier.reasoningEffort() == null;
    }


    static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }
}
