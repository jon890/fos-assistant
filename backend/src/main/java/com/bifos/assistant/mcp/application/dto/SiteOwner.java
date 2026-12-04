package com.bifos.assistant.mcp.application.dto;

/**
 * 그 주소를 맡는 플러그인과 요청자의 연결 상태다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 맡는 사이트」).
 *
 * @param connectorId 플러그인 번호
 * @param title 카탈로그의 플러그인 이름
 * @param connected 요청자의 연결이 지금 쓸 수 있는 상태({@code READY})인가
 * @param link 그 플러그인의 연결 화면 주소
 */
public record SiteOwner(String connectorId, String title, boolean connected, String link) {
}
