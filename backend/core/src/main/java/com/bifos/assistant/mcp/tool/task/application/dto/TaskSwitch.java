package com.bifos.assistant.mcp.tool.task.application.dto;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/** 도구가 바꾸는 켜짐과 멈춤이다. */
public enum TaskSwitch {
    PAUSED,
    ACTIVE;


    @JsonValue
    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }
}
