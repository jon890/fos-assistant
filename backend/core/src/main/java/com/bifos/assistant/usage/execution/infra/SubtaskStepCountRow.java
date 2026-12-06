package com.bifos.assistant.usage.execution.infra;

/** {@link ExecutionProgressRepository#countCompletedTools} 가 읽는 하위 작업 하나의 마친 도구 호출 수다. */
public interface SubtaskStepCountRow {

    Long getSubtaskId();


    Long getSteps();
}
