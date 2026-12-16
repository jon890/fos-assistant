package com.bifos.assistant.chat.turn.application.dto;

import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;

/** 답 아래 맡긴 줄에 보이는 상태다. */
public enum DelegationLineStatus {
    RUNNING,
    WAITING,
    BROWSER_WAIT,
    TIMED_OUT,
    SUCCEEDED,
    FAILED,
    CANCELLED;


    public static DelegationLineStatus of(ExecutionStatus status) {
        return switch (status) {
            case RUNNING -> RUNNING;
            case SUCCEEDED -> SUCCEEDED;
            case FAILED -> FAILED;
            case CANCELLED -> CANCELLED;
        };
    }
}
