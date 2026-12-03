package com.bifos.assistant.mcp.application.dto;

/**
 * 그 주소를 맡는 플러그인과 요청자의 연결 상태다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 맡는 사이트」).
 *
 * @param connectorId 플러그인 번호
 * @param title 카탈로그의 플러그인 이름
 * @param available 그 사용자가 쓸 수 있는가. 거짓이면 관리자가 쓰지 않게 했다
 * @param connected 요청자의 연결이 지금 쓸 수 있는 상태({@code READY})인가
 * @param link 그 플러그인의 연결 화면 주소
 */
public record SiteOwner(String connectorId, String title, boolean available, boolean connected, String link) {
}
