package com.bifos.assistant.connector.handoff.application.dto;

/** 큰 작업 카드의 하위 작업 줄 상태다. 스펙의 "하위 작업 줄의 상태" 표와 같다(docs/features/agent/multi-task-card/spec.md). */
public enum SubtaskLineState {
    /** 진행 중 */
    RUNNING,
    /** 차례 대기 */
    QUEUED,
    /** 앞 작업 대기 */
    WAITING_PREVIOUS,
    /** 브라우저 대기 */
    BROWSER_WAIT,
    /** 확인 필요 */
    NEEDS_ACTION,
    /** 끝남 */
    SUCCEEDED,
    /** 실패 */
    FAILED,
    /** 앞 작업이 실패해 하지 않음 */
    SKIPPED,
    /** 그만둠 */
    STOPPED;


    /** 끝나지 않은 줄인가. */
    public boolean open() {
        return this != SUCCEEDED && this != FAILED && this != SKIPPED && this != STOPPED;
    }
}
