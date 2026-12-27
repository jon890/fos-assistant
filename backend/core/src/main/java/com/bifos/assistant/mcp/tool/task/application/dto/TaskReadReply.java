package com.bifos.assistant.mcp.tool.task.application.dto;

/** 예약 작업 하나를 지시문과 함께 읽은 결과다. */
public record TaskReadReply(TaskToolStatus status, TaskReadItem task) implements TaskToolResult {

    public TaskReadReply(TaskReadItem task) {
        this(TaskToolStatus.OK, task);
    }
}
