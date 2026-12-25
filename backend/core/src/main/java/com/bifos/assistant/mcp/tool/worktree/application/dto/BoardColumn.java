package com.bifos.assistant.mcp.tool.worktree.application.dto;

import com.fasterxml.jackson.annotation.JsonValue;
import lombok.RequiredArgsConstructor;

/** 작업 조회 도구가 모델과 주고받는 보드의 열이다. */
@RequiredArgsConstructor
public enum BoardColumn {
    /** 사람 차례다. */
    WAITING("waiting"),
    RUNNING("running"),
    FINISHED("finished");


    private final String wire;


    @JsonValue
    public String wire() {
        return wire;
    }
}
