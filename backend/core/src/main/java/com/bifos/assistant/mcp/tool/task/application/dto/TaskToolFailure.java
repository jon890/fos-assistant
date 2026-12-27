package com.bifos.assistant.mcp.tool.task.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 하지 못한 까닭이다.
 *
 * @param candidates 이름이 같은 작업이 여럿일 때의 후보
 * @param room 켜진 작업과 합쳐 하루 한도를 넘었을 때의 합계. 칸이 같은 층에 나온다
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TaskToolFailure(
    TaskToolStatus status, String message, @Nullable List<TaskNameMatch> candidates, @JsonUnwrapped @Nullable TaskDailyRoom room)
    implements
        TaskToolResult {

    public TaskToolFailure(TaskToolStatus status, String message) {
        this(status, message, null, null);
    }
}
