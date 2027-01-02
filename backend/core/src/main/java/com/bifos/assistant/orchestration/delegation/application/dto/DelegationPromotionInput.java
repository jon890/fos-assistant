package com.bifos.assistant.orchestration.delegation.application.dto;

import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.orchestration.delegation.domain.DelegationGuidance;

/** 질문으로 일이 될 때 실행에서 한 번 읽어 옮길 지시, 고른 단계, 별도 안내다. */
public record DelegationPromotionInput(String task, ModelTier tier, DelegationGuidance guidance) {

    @Override
    public String toString() {
        return "[위임의 저장할 입력]";
    }
}
