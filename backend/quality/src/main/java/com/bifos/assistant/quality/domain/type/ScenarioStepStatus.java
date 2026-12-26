package com.bifos.assistant.quality.domain.type;

/** 시나리오 단계 하나의 결과다. 제품이 기대와 다른 것({@link #FAILED})과 실행이 끊기거나 판정하지 못한 것을 나눈다. */
public enum ScenarioStepStatus {
    /** 시도하지 않았다. 앞 단계가 통과하지 못했거나 실행이 멈췄다. */
    NOT_RUN,
    RUNNING,
    PASSED,
    /** 제품이 기대와 다르게 동작했다. */
    FAILED,
    /** 단계 상한 안에 끝나지 않았다. */
    TIMED_OUT,
    /** 판정 모델이 답하지 못했거나 실행기가 예외로 멈췄다. 제품 실패가 아니다. */
    ERROR,
    /** 서버가 다시 떴거나 실행 마감이 지나 시작한 단계가 끊겼다. */
    INTERRUPTED
}
