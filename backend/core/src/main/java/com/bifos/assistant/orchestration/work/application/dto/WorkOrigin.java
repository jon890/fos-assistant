package com.bifos.assistant.orchestration.work.application.dto;

/** 맡기기를 부른 실행의 종류다. 일은 사람의 turn 과 결과 답 자동 turn 의 루트만 만든다(docs/features/agent/multi-task-card/design.md 의 DECISION14). */
public enum WorkOrigin {
    /** 일을 만든다 */
    WORK,
    /** 하위 작업의 실행이나 그 아래 실행이다. {@code agent_delegate} 는 손자 위임이다 */
    INSIDE_SUBTASK,
    /** 위임의 자식, 먼저 살펴보기, 사람이 없는 실행이다. 지금 위임 그대로다 */
    PLAIN
}
