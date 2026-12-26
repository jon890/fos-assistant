package com.bifos.assistant.mcp.tool.delegate.application.dto;

/** {@code agent_list} 의 인자다. 받는 칸이 없다. 인자를 아예 받지 않는 도구의 스키마에는 빈 {@code required} 가 들어가, 이 도구가 전부터 알린 스키마를 지키려고 빈 record 를 둔다. */
public record AgentListArguments() {
}
