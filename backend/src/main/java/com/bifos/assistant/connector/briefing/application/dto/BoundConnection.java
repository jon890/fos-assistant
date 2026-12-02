package com.bifos.assistant.connector.briefing.application.dto;

import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import java.util.List;

/** 브리핑이 볼 연결과 그 연결이 붙은 에이전트 번호다. */
public record BoundConnection(ConnectorConnection connection, List<Long> agentIds) {
}
