package com.bifos.assistant.task.infra.projection;

/**
 * 실행이 시작한 도구 하나다. 다리 도구({@code tool_call})로 부른 도구는 {@code calledToolName} 에 있다.
 */
public record ToolStartRow(Long executionId, String toolName, String calledToolName) {
}
