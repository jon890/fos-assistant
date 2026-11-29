package com.bifos.assistant.connector.handoff.application.dto;

/** 맡긴 일 카드의 상태다. 겹치면 확인 필요, 진행 중, 끝 상태 순으로 앞선다. */
public enum TaskCardState {
    NEEDS_ACTION,
    RUNNING,
    SUCCEEDED,
    FAILED,
    STOPPED
}
