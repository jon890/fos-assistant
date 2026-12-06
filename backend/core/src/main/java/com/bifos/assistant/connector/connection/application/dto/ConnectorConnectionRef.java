package com.bifos.assistant.connector.connection.application.dto;

/** 연결 하나를 가리키는 사용자와 플러그인이다. */
public record ConnectorConnectionRef(Long userId, String connectorId) {
}
