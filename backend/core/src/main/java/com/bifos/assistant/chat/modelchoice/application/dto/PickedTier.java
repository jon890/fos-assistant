package com.bifos.assistant.chat.modelchoice.application.dto;

import com.bifos.assistant.model.domain.type.ModelTier;

/**
 * 비서가 맡기며 준 단계 이름을 확인한 결과다.
 *
 * @param tier 고른 단계. 고르지 않았거나 거절이면 null 이다
 * @param problem 그 단계로 맡길 수 없는 까닭과 고칠 방법. 맡길 수 있으면 null 이다
 */
public record PickedTier(ModelTier tier, String problem) {

    /** 고르지 않았다. 부모와 같은 단계로 돈다. */
    public static final PickedTier NONE = new PickedTier(null, null);


    public static PickedTier of(ModelTier tier) {
        return new PickedTier(tier, null);
    }


    public static PickedTier rejected(String problem) {
        return new PickedTier(null, problem);
    }


    public boolean accepted() {
        return problem == null;
    }
}
