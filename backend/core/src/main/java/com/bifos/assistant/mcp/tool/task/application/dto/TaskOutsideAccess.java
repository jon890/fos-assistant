package com.bifos.assistant.mcp.tool.task.application.dto;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/** 이 작업이 바깥 서비스에 쓰는지다. */
public enum TaskOutsideAccess {
    DIRECTED_WRITES,
    READ_ONLY;


    @JsonValue
    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }
}
