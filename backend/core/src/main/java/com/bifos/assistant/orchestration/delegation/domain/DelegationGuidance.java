package com.bifos.assistant.orchestration.delegation.domain;

/** 모델에만 붙일 선택 안내다. 지시, 권한, 관련 기억 질문의 일부가 아니다. 저장에서 읽을 때도 따로 둔다. */
public record DelegationGuidance(String text) {
    public DelegationGuidance {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("empty delegation guidance");
        }
    }


    @Override
    public String toString() {
        return "[위임 보조 안내]";
    }
}
