package com.bifos.assistant.orchestration.domain.type;

/**
 * 하위 작업 줄의 저장 상태다(docs/features/agent/multi-task-card/design.md 의 「하위 작업의 상태」).
 *
 * <p>화면의 줄 상태는 이 값과 남은 기다림으로 카드 조회가 계산한다. 끝 상태는 넷이고 다시 바뀌지 않는다.
 */
public enum SubtaskStatus {
    /** 차례나 앞 하위 작업을 기다린다 */
    WAITING,
    /** 실행을 시작했거나 시작하는 중이다. 하위 작업 4자리에 센다 */
    RUNNING,
    /** 실행이 끝났는데 사람 손(넘기기, 승인)을 기다린다 */
    PAUSED,
    /** 브라우저 차례를 기다린다 */
    BROWSER_WAIT,
    SUCCEEDED,
    FAILED,
    /** 앞 하위 작업이 실패해 하지 않았다 */
    SKIPPED,
    /** 그만뒀다 */
    STOPPED;


    /** 다시 바뀌지 않는 끝 상태인가. */
    public boolean terminal() {
        return this == SUCCEEDED || this == FAILED || this == SKIPPED || this == STOPPED;
    }
}
