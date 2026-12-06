package com.bifos.assistant.connector.connection.application.dto;

/**
 * 결과 메시지의 출처 아이콘을 그릴 플러그인 하나의 이름과 아이콘이다(check-result-message 설계 「화면」).
 *
 * @param id 플러그인 id(manifest id). 결과 메시지 줄의 {@code connectorId} 와 같다
 * @param icon manifest 가 선언한 아이콘. 없으면 null 이고 화면은 기본 아이콘을 그린다
 */
public record ConnectorIconView(String id, String title, String icon) {
}
