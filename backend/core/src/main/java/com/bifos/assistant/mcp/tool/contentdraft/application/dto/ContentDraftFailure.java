package com.bifos.assistant.mcp.tool.contentdraft.application.dto;

import com.bifos.assistant.shared.error.ErrorCode;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/**
 * 없는 칸은 내지 않는다.
 *
 * @param currentRevision 충돌일 때의 지금 판
 * @param message 모델이 고칠 방법을 알리는 고정 문구. 예외의 글은 넣지 않는다
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ContentDraftFailure(ErrorCode code, @Nullable Long currentRevision, @Nullable String message) {
}
