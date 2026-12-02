package com.bifos.assistant.connector.connection.domain;

/** 브리핑 후보인 준비된 연결과 준비된 바인딩의 에이전트 번호다. 바인딩이 없으면 번호는 null 이다. */
public record BriefingBinding(ConnectorConnection connection, Long agentId) {
}
