package com.bifos.assistant.feedback.domain.type;

/** 기억 정비 규칙이 돈 모드다. 상수 이름이 {@code decision_feedback_event.detail} 의 {@code mode} 글자다. */
public enum MaintenanceMode {
    /** 규칙에 걸린 문서를 바로 보관하고 근거를 남긴다. */
    APPLY,
    /** 옛 후보다. 지금은 쓰지 않지만 저장된 사건 줄이 남아 있을 수 있어 이름을 지우지 않는다. */
    PROPOSE
}
