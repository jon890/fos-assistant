package com.bifos.assistant.connector.connection.application.dto;

/**
 * 함께 연결하면 좋은 플러그인 하나와 그것을 요청자가 연결했는지다. 카탈로그에 있는 플러그인만 만든다.
 *
 * @param title 그 플러그인의 이름
 * @param connected 요청자의 그 연결이 {@code READY} 인가
 */
public record ConnectorCompanionSummary(String id, String title, String reason, boolean connected) {
}
