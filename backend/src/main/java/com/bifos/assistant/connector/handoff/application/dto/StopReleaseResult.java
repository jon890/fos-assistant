package com.bifos.assistant.connector.handoff.application.dto;

/** [이어 하기] 가 다시 시키기 전에 멈춘 넘기기를 놓은 답이다(docs/features/proactive/resume-yesterday/design.md 의 「다시 시키기(PR2)」). */
public enum StopReleaseResult {
    /** 이 요청이 넘기기를 닫았다. */
    CLOSED,
    /** 넘기기가 이미 닫혀 있었다. */
    ALREADY_CLOSED,
    /** 하위 작업 실행의 넘기기라 그 하위 작업을 그만뒀다. */
    SUBTASK_STOPPED,
    /** 그 하위 작업에 승인한 실행이 돈다. 바꾼 것이 없다. */
    APPROVED_RUNNING
}
