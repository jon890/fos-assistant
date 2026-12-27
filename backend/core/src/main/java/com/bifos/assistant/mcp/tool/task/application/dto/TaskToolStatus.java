package com.bifos.assistant.mcp.tool.task.application.dto;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/** 예약 작업 도구가 모델에게 주는 상태다. */
public enum TaskToolStatus {
    OK,
    CREATED,
    /** 이름과 시각이 같은 작업이 이미 있어 새로 만들지 않았다. */
    EXISTS,
    UPDATED,
    PAUSED,
    ACTIVE,
    DELETED,
    NOT_FOUND,
    AMBIGUOUS,
    INVALID,
    INVALID_SCHEDULE,
    DAILY_LIMIT,
    TASK_LIMIT,
    /** 읽은 지시문이 지금 것이 아니다. */
    STALE,
    REQUEST_QUOTES,
    REQUEST_IDS,
    /** 사용자가 없는 실행은 하지 못하는 일이다. */
    USER_ONLY,
    NOTIFY_ON_WATCH,
    START_TEXT_ON_WATCH,
    START_TEXT_NOT_ALLOWED,
    START_TEXT_HIDDEN_CHARACTERS,
    INSTRUCTION_HIDDEN_CHARACTERS,
    SITE_BLOCKED,
    UNKNOWN_SKILL,
    AGENT_UNAVAILABLE,
    UNAVAILABLE;


    @JsonValue
    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }
}
