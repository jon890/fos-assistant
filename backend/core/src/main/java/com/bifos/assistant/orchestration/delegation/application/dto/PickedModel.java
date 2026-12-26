package com.bifos.assistant.orchestration.delegation.application.dto;

import com.bifos.assistant.model.domain.type.ModelTier;
import java.util.Objects;

/**
 * 비서가 일을 맡기며 고른 모델 단계다. 고르지 않은 맡김에는 없다.
 *
 * @param tier 고른 단계
 * @param categoryFrom 부모 없이 도는 일이 범주를 따를 실행. 부모가 있거나 대화의 범주를 따르면 null 이다
 */
public record PickedModel(ModelTier tier, Long categoryFrom) {

    public PickedModel {
        Objects.requireNonNull(tier);
    }


    /** 고르지 않았으면 null 이다. */
    public static PickedModel of(ModelTier tier) {
        return tier == null ? null : new PickedModel(tier, null);
    }
}
