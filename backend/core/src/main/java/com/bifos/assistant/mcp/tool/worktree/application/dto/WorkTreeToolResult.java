package com.bifos.assistant.mcp.tool.worktree.application.dto;

import java.util.Map;

/**
 * 작업 조회 도구 하나의 결과다. MCP 도구가 {@code body} 를 JSON 글로 바꿔 바깥 글로 감싼다.
 *
 * @param error 하지 못했는가. 참이면 {@code body} 의 {@code status} 와 {@code message} 가 까닭이다
 */
public record WorkTreeToolResult(boolean error, Map<String, Object> body) {

    public static WorkTreeToolResult ok(Map<String, Object> body) {
        return new WorkTreeToolResult(false, body);
    }


    public static WorkTreeToolResult failed(String status, String message) {
        return new WorkTreeToolResult(true, Map.of("status", status, "message", message));
    }
}
