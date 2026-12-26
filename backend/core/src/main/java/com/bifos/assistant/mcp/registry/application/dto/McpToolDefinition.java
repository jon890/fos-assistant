package com.bifos.assistant.mcp.registry.application.dto;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.domain.McpToolRule;
import java.util.Set;

/**
 * 등록한 도구 하나의 정의다.
 *
 * @param order 모델이 받는 목록의 자리
 * @param description 영어 요지 뒤에 한국어 설명을 붙인 글
 * @param rules 부를 수 있는 조건. 모델에게 주지 않는다
 */
public record McpToolDefinition(McpToolName name, int order, String description, ToolSchema inputSchema, Set<McpToolRule> rules) {
}
