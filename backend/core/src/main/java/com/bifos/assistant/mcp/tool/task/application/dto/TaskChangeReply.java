package com.bifos.assistant.mcp.tool.task.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import lombok.Builder;
import org.jspecify.annotations.Nullable;

/**
 * 만들거나 고치거나 멈추거나 지운 결과다.
 *
 * @param task 바꾼 뒤의 요약. 지웠으면 지우기 전의 것이다
 * @param instruction 이미 있는 지켜보기가 보는 것. {@code <external-data>} 로 감싼다
 * @param scheduledWrites 묻지 않고 쓸 수 있는 도구의 이름
 */
@Builder(toBuilder = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TaskChangeReply(
    TaskToolStatus status, TaskToolItem task, @Nullable String instruction,
    @JsonProperty("outside_access") @Nullable TaskOutsideAccess outsideAccess,
    @JsonProperty("scheduled_writes") @Nullable List<String> scheduledWrites, @Nullable String message)
    implements
        TaskToolResult {
}
