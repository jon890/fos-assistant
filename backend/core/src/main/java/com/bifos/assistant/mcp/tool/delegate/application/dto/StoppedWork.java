package com.bifos.assistant.mcp.tool.delegate.application.dto;

import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskStopResult;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

/** 일 전체나 하위 작업 하나를 그만둔 결과다. 청한 번호의 칸만 나온다. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record StoppedWork(@JsonProperty("subtask_id") @Nullable Long subtaskId, @JsonProperty("work_id") @Nullable Long workId, SubtaskStopResult result) {
}
