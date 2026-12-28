package com.bifos.assistant.mcp.tool.delegate.application.dto;

import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Builder;
import org.jspecify.annotations.Nullable;

/**
 * 맡긴 실행 하나의 상태다. run 번호, profile, 토큰 수, 금액, 예외 문구는 싣지 않는다.
 *
 * @param partialOutput 실패로 멈추기 전까지 쓴 답
 * @param ask 맡은 에이전트가 올린 질문의 상태. 이때 결과 글 대신 {@code note} 를 준다
 * @param questions 답을 기다리는 질문의 이름과 묻는 까닭. 맡은 에이전트가 쓴 글이라 감싼다
 * @param stopRequested 중지를 청했는데 아직 도는 중이면 참, 아니면 null
 */
@Builder(toBuilder = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ExecutionState(
    @JsonProperty("execution_id") Long executionId, ExecutionStatus status, @Nullable String output, @JsonProperty("error_code") @Nullable String errorCode, @Nullable String error,
    @JsonProperty("partial_output") @Nullable String partialOutput, @Nullable String next, @Nullable String ask, @Nullable String questions, @Nullable String note,
    @JsonProperty("stop_requested") @Nullable Boolean stopRequested) {
}
