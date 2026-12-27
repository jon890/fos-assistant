package com.bifos.assistant.mcp.tool.connector.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;

/** {@code connection_resume} 의 인자다. */
public record ConnectionResumeArguments(
    @ToolField(name = "connector_id", value = "알림의 그 서비스 줄에 적힌 값", minLength = 1, maxLength = 80) String connectorId,
    @ToolField("사용자가 앞서 부탁한 일을 이어서 하기를 바라면 true. 같은 답에서 true 로 부른 뒤 그만두라고 하면 false") boolean resume) {
}
