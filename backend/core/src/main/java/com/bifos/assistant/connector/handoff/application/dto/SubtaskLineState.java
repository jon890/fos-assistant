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
    /** 시간 지남. 멈췄고 사람 손은 없고 수명이 지난 고르기 카드나 구매 승인 카드가 있다. 다시 찾기나 그만두기를 기다린다 */
    TIMED_OUT,
    /** 끝남 */
    SUCCEEDED,
    /** 실패 */
    FAILED,
    /** 앞 작업이 실패해 하지 않음 */
    SKIPPED,
    /** 그만둠 */
    STOPPED;


    /** 끝나지 않은 줄인가. 시간 지남은 사람이 다시 찾기를 누를 때까지 서 있으므로 끝나지 않은 줄이지만 진행 중으로 세지 않는다. */
    public boolean open() {
        return this != SUCCEEDED && this != FAILED && this != SKIPPED && this != STOPPED;
    }


    /** 진행 중이거나 차례를 기다리는 줄인가. 카드를 진행 중으로 만든다. */
    public boolean moving() {
        return open() && this != TIMED_OUT;
    }
}
