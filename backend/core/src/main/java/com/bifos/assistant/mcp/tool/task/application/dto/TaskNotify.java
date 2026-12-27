package com.bifos.assistant.mcp.tool.task.application.dto;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/** 도구가 받는 알림 설정이다. */
public enum TaskNotify {
    ALWAYS,
    ON_FAILURE,
    NEVER;


    @JsonValue
    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }
}
