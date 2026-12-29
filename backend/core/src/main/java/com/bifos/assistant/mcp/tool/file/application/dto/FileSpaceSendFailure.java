package com.bifos.assistant.mcp.tool.file.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * {@code file_space_send} 가 보내지 않은 까닭이다.
 *
 * @param connections 고를 연결. 비면 결과에서 뺀다
 */
public record FileSpaceSendFailure(boolean confirmed, String status, String message,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<SelfFileMailOutcome.Connection> connections) {
}
