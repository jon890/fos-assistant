package com.bifos.assistant.mcp.tool.delegate.application.dto;

import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Builder;
import org.jspecify.annotations.Nullable;

/**
 * {@code agent_delegate} 가 하위 작업 하나인 일로 맡긴 결과다.
 *
 * @param executionId 아직 실행이 붙지 않았으면 null
 * @param error 실패한 줄의 결과 글. 이때 {@code output} 은 없다
 * @param questions 답을 기다리는 질문의 이름과 묻는 까닭. 맡은 에이전트가 쓴 글이라 감싼다
 */
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DelegatedWork(
    @JsonProperty("work_id") Long workId, @JsonProperty("subtask_id") Long subtaskId, @JsonProperty("execution_id") @Nullable Long executionId, SubtaskStatus status,
    @Nullable String error, @Nullable String output, @Nullable String questions, @JsonProperty("waiting_for") @Nullable String waitingFor, @Nullable String note) {
}
