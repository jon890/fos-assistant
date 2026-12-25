package com.bifos.assistant.hermes.application.dto;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/** 실패한 MCP 서버 probe 의 까닭 분류다. 로그에 {@link #word()} 로 남긴다. */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum ConnectorProbeFailure {
    /** 실패했는데 대시보드가 까닭을 내지 않았다. */
    UNKNOWN("unknown"),
    OAUTH_REQUIRED("oauth_required"),
    TIMEOUT("timeout"),
    CONNECTION_CLOSED("connection_closed"),
    COMMAND_NOT_FOUND("command_not_found"),
    /** 까닭은 왔지만 위의 어느 것도 아니다. */
    ERROR("error");


    private final String word;
}
