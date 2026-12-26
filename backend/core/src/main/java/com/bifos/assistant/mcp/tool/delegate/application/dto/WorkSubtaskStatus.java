package com.bifos.assistant.mcp.tool.delegate.application.dto;

import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;

/** 모델에게 보이는 하위 작업의 상태다. 저장 상태({@link SubtaskStatus})에 기한이 지난 카드를 더한 것이다. */
public enum WorkSubtaskStatus {
    WAITING,
    RUNNING,
    PAUSED,
    BROWSER_WAIT,
    SUCCEEDED,
    FAILED,
    SKIPPED,
    LOGIN_EXPIRED,
    STOPPED,
    PLANNED,
    UNSTARTED,
    /** 사람이 고르지 않아 카드의 선택 기한이 지났다 */
    TIMED_OUT;


    public static WorkSubtaskStatus of(SubtaskStatus status) {
        return switch (status) {
            case WAITING -> WAITING;
            case RUNNING -> RUNNING;
            case PAUSED -> PAUSED;
            case BROWSER_WAIT -> BROWSER_WAIT;
            case SUCCEEDED -> SUCCEEDED;
            case FAILED -> FAILED;
            case SKIPPED -> SKIPPED;
            case LOGIN_EXPIRED -> LOGIN_EXPIRED;
            case STOPPED -> STOPPED;
            case PLANNED -> PLANNED;
            case UNSTARTED -> UNSTARTED;
        };
    }
}
