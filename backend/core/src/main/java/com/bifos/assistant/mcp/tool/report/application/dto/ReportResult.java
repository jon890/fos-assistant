package com.bifos.assistant.mcp.tool.report.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/**
 * 받은 보고의 결과다.
 *
 * @param saved 보고를 저장했는지. 연결 카드만 닫았으면 거짓이다
 * @param note 저장하지 않았을 때 모델이 이어서 할 일
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ReportResult(boolean saved, @Nullable String note) {
}
