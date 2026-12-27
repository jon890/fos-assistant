package com.bifos.assistant.mcp.tool.task.application.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** 요청자의 예약 작업 목록과 하루 합계다. */
public record TaskListReply(
    TaskToolStatus status, @JsonProperty("daily_used") int dailyUsed, @JsonProperty("daily_limit") int dailyLimit, List<TaskToolItem> tasks)
    implements
        TaskToolResult {

    public TaskListReply(int dailyUsed, int dailyLimit, List<TaskToolItem> tasks) {
        this(TaskToolStatus.OK, dailyUsed, dailyLimit, tasks);
    }
}
