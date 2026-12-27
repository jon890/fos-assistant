package com.bifos.assistant.mcp.registry.application.port;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.registry.application.dto.ToolVariant;

/**
 * 운영 중에 바꾸는 설정에 따라 설명이나 스키마가 달라지는 옛 방식({@code @McpToolMethod})의 도구 bean 이 구현한다. 등록부는 정의를 낼 때마다 물어 지금 설정의 정의를 낸다.
 *
 * <p>{@link McpTool} 을 구현한 새 도구는 이 인터페이스 대신 {@link McpTool#variant()} 를 다시 정의한다. 설정과 상관없이 정의가 하나인 도구는 구현하지 않는다.
 */
public interface VariableTools {
    /** @param tool 이 bean 에 있는 도구의 이름 */
    ToolVariant variantOf(McpToolName tool);
}
