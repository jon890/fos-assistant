package com.bifos.assistant.mcp.browser.application.dto;

import com.bifos.assistant.browser.login.domain.type.ValueFillStatus;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import org.jspecify.annotations.Nullable;

/** 넣은 결과와 평소 읽기 도구가 내보내는 화면 글이다. 중간에 멈추면 화면 대신 그 까닭을 준다. */
public record SecretFillScreen(@Nullable ValueFillStatus status, McpToolResult screen) {
}
