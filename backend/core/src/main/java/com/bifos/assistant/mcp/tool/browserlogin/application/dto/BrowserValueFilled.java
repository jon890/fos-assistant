package com.bifos.assistant.mcp.tool.browserlogin.application.dto;

import tools.jackson.databind.JsonNode;

/**
 * {@code browser_secret_fill} 의 결과다. 넣은 값은 없다.
 *
 * @param screen 넣은 뒤, 또는 넣지 않은 지금 화면의 읽기
 */
public record BrowserValueFilled(String status, String message, JsonNode screen) {
}
