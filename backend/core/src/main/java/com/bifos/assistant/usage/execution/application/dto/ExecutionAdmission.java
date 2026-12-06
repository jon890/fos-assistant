package com.bifos.assistant.usage.execution.application.dto;

/** 실행 줄을 만들 때 사용자 실행 한도를 어떻게 볼지다(ADR-069). 저장하지 않는다. */
public enum ExecutionAdmission {
    /** 대화 turn 의 루트 줄. turn 자리가 이미 세었으므로 다시 보지 않는다 */
    TURN_ROOT,
    /** 흐름 단계와 위임 자식. 쥔 자리가 max-running 보다 작아야 한다 */
    CHILD,
    /** 매일 깨우기의 위임 자식. 사용자 대화를 위해 적어도 한 자리를 남긴다. */
    BACKGROUND_CHILD,
    /** 하위 작업 안에서 다시 맡긴 실행(손자). BACKGROUND_CHILD 처럼 한 자리를 남기고, 하위 작업 4자리가 찼으면 거절한다 */
    SUBTASK_DESCENDANT,
    /** 추천 질문 등의 백그라운드 실행. 줄을 만든 뒤에도 background-reserve 자리가 남아야 한다 */
    BACKGROUND
}
