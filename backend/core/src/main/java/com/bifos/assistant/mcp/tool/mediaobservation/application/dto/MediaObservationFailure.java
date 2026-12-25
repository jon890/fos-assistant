package com.bifos.assistant.mcp.tool.mediaobservation.application.dto;

import com.bifos.assistant.shared.error.ErrorCode;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/** @param currentRevision 충돌일 때의 지금 판. 없으면 칸을 내지 않는다 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MediaObservationFailure(ErrorCode code, @Nullable Long currentRevision) {
}
