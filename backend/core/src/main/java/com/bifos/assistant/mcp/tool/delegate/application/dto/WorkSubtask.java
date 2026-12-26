package com.bifos.assistant.mcp.tool.delegate.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import lombok.Builder;
import org.jspecify.annotations.Nullable;

/**
 * 하위 작업 줄 하나의 상태다.
 *
 * @param after 먼저 끝나야 하는 하위 작업 번호. 없으면 null
 * @param error 실패한 줄의 결과 글. 이때 {@code output} 은 없다
 * @param questions 답을 기다리는 질문의 이름과 묻는 까닭
 * @param waitingFor 멈춘 줄이 기다리는 것
 */
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public record WorkSubtask(
    @JsonProperty("subtask_id") Long subtaskId, String name, @JsonProperty("agent_code") @Nullable String agentCode, WorkSubtaskStatus status, @Nullable String note,
    @Nullable List<Long> after, @Nullable String error, @Nullable String output, @Nullable String ask, @Nullable String questions,
    @JsonProperty("waiting_for") @Nullable String waitingFor) {
}
