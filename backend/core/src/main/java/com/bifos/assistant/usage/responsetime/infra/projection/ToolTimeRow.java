package com.bifos.assistant.usage.responsetime.infra.projection;

/** 끝난 도구 호출이 있는 실행 하나의 도구 시간이다. */
public interface ToolTimeRow {

    Long getExecutionId();


    /** 걸린 시간을 아는 호출의 시간 합이다. */
    long getTotalMs();


    /** 걸린 시간을 모르는 호출 수다. */
    int getUnknownCalls();
}
