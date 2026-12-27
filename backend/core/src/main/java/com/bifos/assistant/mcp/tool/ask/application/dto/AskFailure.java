package com.bifos.assistant.mcp.tool.ask.application.dto;

/**
 * 질문을 올리지 못한 까닭이다. 다음 방법은 {@code McpToolResult} 가 {@code next} 칸으로 더한다.
 *
 * @param code 거절 코드. 예: {@code INVALID_ASK}
 */
public record AskFailure(String code, String message) {
}
