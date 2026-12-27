package com.bifos.assistant.mcp.tool.connector.application.dto;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/** {@code connection_resume} 이 모델에게 주는 상태다. */
public enum ConnectionResumeStatus {
    /** 이 답이 끝난 뒤 서버가 준비를 기다렸다가 한 번 이어 간다. */
    WILL_RESUME,
    /** 이어 가지 않는다. */
    WILL_NOT_RESUME,
    /** 준비가 실패했거나 연결이 끊겨 기다려도 쓸 수 없다. */
    PREPARATION_FAILED,
    /** 이 답이 준비를 기다린다고 안내받은 서비스가 아니다. */
    NOT_WAITING;


    @JsonValue
    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }
}
