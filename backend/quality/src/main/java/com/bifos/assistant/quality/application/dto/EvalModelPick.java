package com.bifos.assistant.quality.application.dto;

import com.bifos.assistant.quality.domain.EvalResult.PinnedModel;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;

/** 문항 대화가 돌 모델이다. 고정한 모델이 있으면 단계보다 앞선다. */
public record EvalModelPick(ModelTier tier, ModelChoice model) {

    public PinnedModel pinned() {
        return model == null ? null : new PinnedModel(model.provider(), model.model(), model.reasoningEffort());
    }
}
