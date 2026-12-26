package com.bifos.assistant.mcp.browser.application.dto;

import com.bifos.assistant.browser.login.domain.type.ValueFillStatus;
import tools.jackson.databind.JsonNode;

/** 저장한 값을 넣은 결과와 그 뒤의 화면이다. 화면을 읽지 못했으면 {@code screen} 이 그 까닭이다. */
public record ValueFilled(ValueFillStatus status, JsonNode screen) {
}
