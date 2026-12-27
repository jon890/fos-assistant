package com.bifos.assistant.mcp.tool.task.application.dto;

/**
 * 예약 작업 도구 하나의 결과다. MCP 도구가 이 값을 JSON 글로 바꿔 낸다. 하지 못했으면 {@link TaskToolFailure} 다.
 */
public sealed interface TaskToolResult permits TaskListReply, TaskReadReply, TaskChangeReply, TaskToolFailure {

    TaskToolStatus status();
}
