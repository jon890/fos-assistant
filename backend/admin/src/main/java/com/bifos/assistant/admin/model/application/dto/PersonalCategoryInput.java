package com.bifos.assistant.admin.model.application.dto;

import com.bifos.assistant.chat.modelchoice.application.dto.ModelTierOptions;
import java.util.List;

/**
 * 관리자 저장 요청의 개인 구독 범주 하나다. 칸의 provider 는 비어야 한다.
 *
 * @param addedModels 추가한 모델 이름 전체. null 이면 저장된 이름을 그대로 둔다
 */
public record PersonalCategoryInput(boolean enabled, List<ModelTierOptions.Tier> tiers, List<String> addedModels) {

    public PersonalCategoryInput(boolean enabled, List<ModelTierOptions.Tier> tiers) {
        this(enabled, tiers, null);
    }
}
