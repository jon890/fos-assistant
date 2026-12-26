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


    /** 이 서비스의 화면을 맡는 예약 번호다. 플러그인이 아니라 연결할 수 없다. */
    public static final String OWN_SERVICE = "own-service";

    public static SiteOwner ownService() {
        return new SiteOwner(OWN_SERVICE, "이 서비스", false, "/");
    }


    public boolean isOwnService() {
        return OWN_SERVICE.equals(connectorId);
    }
}
